package com.maxqiu.iotlab.server.service;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.maxqiu.iotlab.protocol.ProtocolException;
import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.properties.CollectionProperties;
import com.maxqiu.iotlab.server.telemetry.PointSample;
import com.maxqiu.iotlab.server.telemetry.PointSampleSink;

import jakarta.annotation.PreDestroy;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 注册表与待执行集合共用短锁，查库和设备通信均在锁外执行。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CollectionScheduler {
    private static final Logger METRICS = LoggerFactory.getLogger("iot.metrics");

    private final CollectionProperties properties;
    private final IotCollectTaskService tasks;
    private final MeterReadService reader;
    private final TaskScheduler timer;
    private final ThreadPoolTaskExecutor workers;
    private final PointSampleSink sink;
    private final IotDeviceService devices;

    // 提交后的刷新和定期核对共用一个线程，防止较早的查询结果覆盖新配置。
    private final ScheduledExecutorService configLoader = Executors
            .newSingleThreadScheduledExecutor(Thread.ofPlatform().name("iot-config-loader").factory());
    private final Map<Long, Registration> registrations = new HashMap<>();
    private final Map<Long, Map<Registration, Trigger>> pendingByDevice = new HashMap<>();
    private final Map<Long, Backoff> backoffs = new HashMap<>();
    private boolean started;
    private boolean refreshQueued;
    private boolean closed;

    @EventListener(ApplicationReadyEvent.class)
    synchronized void start() {
        if (!properties.isEnabled() || started || closed) {
            return;
        }
        started = true;
        METRICS.debug("采集指标,BEGIN");
        configLoader.scheduleWithFixedDelay(this::refresh, 0, properties.getRefreshIntervalMs(), TimeUnit.MILLISECONDS);
    }

    /** 新地址无需继承旧地址的退避，在途请求结束后也不能再为旧地址安排重试。 */
    @TransactionalEventListener
    synchronized void onConnectionChanged(DeviceConnectionChanged event) {
        for (Registration task : List.copyOf(registrations.values())) {
            if (task.deviceId == event.deviceId()) {
                cancel(task);
            }
        }
        requestRefresh();
    }

    /** 提交后用独立线程读取已提交的配置，回滚不触发刷新。 */
    @TransactionalEventListener(CollectionScheduleChanged.class)
    synchronized void requestRefresh() {
        if (!started || closed || refreshQueued) {
            return;
        }
        refreshQueued = true;
        configLoader.execute(() -> {
            synchronized (this) {
                refreshQueued = false;
            }
            refresh();
        });
    }

    private void refresh() {
        try {
            List<IotCollectTask> active = tasks.listSchedulable();
            reconcile(active);
        } catch (RuntimeException exception) {
            // 固定延迟任务抛出异常会终止后续核对。查询失败时不把旧配置当作已删除。
            if (!configLoader.isShutdown()) {
                log.error("刷新采集任务失败，下次核对时重试", exception);
                METRICS.debug("采集指标,ONLINE,UNKNOWN");
            }
            return;
        }
        // 仅在开启指标时随配置核对采样。查库失败不能把所有设备判为离线。
        if (METRICS.isDebugEnabled()) {
            try {
                METRICS.debug("采集指标,ONLINE,{}", devices.countOnline());
            } catch (RuntimeException exception) {
                METRICS.debug("采集指标,ONLINE,UNKNOWN");
                log.warn("在线设备数查询失败", exception);
            }
        }
    }

    synchronized void reconcile(List<IotCollectTask> active) {
        if (closed) {
            return;
        }
        Map<Long, Registration> obsolete = new HashMap<>(registrations);
        for (IotCollectTask task : active) {
            Registration previous = obsolete.remove(task.getId());
            if (previous != null && previous.deviceId == task.getDeviceId()
                    && previous.intervalMs == task.getIntervalMs() && previous.retryCount == task.getRetryCount()
                    && !previous.future.isDone()) {
                continue;
            }
            Registration next = new Registration(task.getId(), task.getDeviceId(), task.getIntervalMs(),
                    task.getRetryCount());
            Duration period = Duration.ofMillis(next.intervalMs);
            Instant firstRun = timer.getClock().instant().plus(period);
            next.nextRun = firstRun;
            next.future = timer.scheduleAtFixedRate(() -> trigger(next), firstRun, period);
            if (previous != null) {
                cancel(previous);
            }
            registrations.put(next.taskId, next);
            log.info("注册自动采集，设备 {}，任务 {}，周期 {} ms", next.deviceId, next.taskId, next.intervalMs);
        }
        for (Registration old : obsolete.values()) {
            cancel(old);
        }
    }

    private void cancel(Registration old) {
        old.future.cancel(false);
        registrations.remove(old.taskId);
        Backoff backoff = backoffs.get(old.deviceId);
        if (backoff != null && backoff.owner == old) {
            backoffs.remove(old.deviceId);
            backoff.cancel();
        }
        Map<Registration, Trigger> pending = pendingByDevice.get(old.deviceId);
        if (pending != null) {
            pending.remove(old);
        }
        log.info("取消原采集周期，设备 {}，任务 {}，周期 {} ms", old.deviceId, old.taskId, old.intervalMs);
    }

    private synchronized void trigger(Registration task) {
        if (!current(task)) {
            return;
        }
        // 固定频率的计划时刻沿注册时的时间轴推进，不能用回调到达时刻代替。
        Instant planned = task.nextRun;
        task.nextRun = planned.plusMillis(task.intervalMs);
        // 有额外尝试时，只有对应的一次性回调可以入队。次数耗尽后等冷却结束后的首个正常周期。
        Backoff backoff = backoffs.get(task.deviceId);
        if (backoff != null && (backoff.retry != null || pendingByDevice.containsKey(task.deviceId)
                || timer.getClock().instant().isBefore(backoff.resumeAt))) {
            traceTrigger(task, planned, 0, "BACKOFF");
            return;
        }
        enqueue(task, planned, 0);
    }

    private synchronized void retry(Backoff backoff) {
        if (backoffs.get(backoff.owner.deviceId) == backoff && current(backoff.owner)) {
            enqueue(backoff.owner, backoff.resumeAt, backoff.retryNumber);
        }
    }

    private void traceTrigger(Registration task, Instant planned, int retryNumber, String status) {
        if (log.isDebugEnabled()) {
            log.debug("采集触发,{},{},{},{},{},{},{},{}", task.deviceId, task.taskId, task.intervalMs,
                    planned.toEpochMilli(), retryNumber, timer.getClock().millis(), workers.getQueueSize(), status);
        }
    }

    private void enqueue(Registration task, Instant planned, int retryNumber) {
        // 同设备最多一个工作项。执行期间按任务去重，保留首次到期顺序。
        Map<Registration, Trigger> pending = pendingByDevice.get(task.deviceId);
        boolean idle = pending == null;
        if (idle) {
            pending = new LinkedHashMap<>();
            pendingByDevice.put(task.deviceId, pending);
        }
        if (pending.containsKey(task)) {
            traceTrigger(task, planned, retryNumber, "MERGED");
            return;
        }
        pending.put(task, new Trigger(task, planned, retryNumber));
        traceTrigger(task, planned, retryNumber, "PENDING");
        if (idle) {
            submit(task.deviceId);
        }
    }

    private void submit(long deviceId) {
        try {
            workers.execute(() -> collect(deviceId));
            if (METRICS.isDebugEnabled()) {
                METRICS.debug("采集指标,WORKERS,{},0", workers.getQueueSize());
            }
        } catch (RejectedExecutionException exception) {
            if (METRICS.isDebugEnabled()) {
                METRICS.debug("采集指标,WORKERS,{},1", workers.getQueueSize());
            }
            pendingByDevice.remove(deviceId);
            Backoff backoff = backoffs.get(deviceId);
            if (backoff != null) {
                // 一次性回调已被消费，不能让后续周期一直等待这个回调。
                backoff.retry = null;
            }
            log.warn("采集工作池已满或已关闭，跳过设备 {} 本次触发", deviceId);
        }
    }

    private void collect(long deviceId) {
        List<Trigger> batch;
        synchronized (this) {
            Map<Registration, Trigger> pending = pendingByDevice.get(deviceId);
            if (pending == null) {
                return;
            }
            batch = List.copyOf(pending.values());
            pending.clear();
        }
        try {
            for (Trigger trigger : batch) {
                if (current(trigger.task()) && !runTask(trigger)) {
                    break;
                }
            }
        } finally {
            synchronized (this) {
                Map<Registration, Trigger> pending = pendingByDevice.get(deviceId);
                if (pending == null || pending.isEmpty()) {
                    pendingByDevice.remove(deviceId);
                } else {
                    // 一批结束后重新排队，把工作线程让给其他设备。
                    submit(deviceId);
                }
            }
        }
    }

    /** 取消句柄无法撤回已提交的回调，用注册对象身份挡住旧周期和已删除任务。 */
    private synchronized boolean current(Registration task) {
        return registrations.get(task.taskId) == task;
    }

    /** 返回 false 表示整台设备进入退避，本批次剩余触发一并丢弃。 */
    private boolean runTask(Trigger trigger) {
        Registration task = trigger.task();
        long actualMs = timer.getClock().millis();
        log.debug("自动采集开始，设备 {}，任务 {}，周期 {} ms", task.deviceId, task.taskId, task.intervalMs);
        CollectionAttempt attempt;
        long startNanos = System.nanoTime();
        try {
            attempt = reader.collect(task.taskId);
        } catch (RuntimeException exception) {
            traceAttempt(trigger, actualMs, startNanos, null);
            resetBackoff(task, false);
            log.error("设备 {} 任务 {} 执行失败", task.deviceId, task.taskId, exception);
            return true;
        }
        traceAttempt(trigger, actualMs, startNanos, attempt);
        ProtocolException failure = attempt.failure();
        if (failure != null && isCommunicationFailure(failure)) {
            RetryDecision decision = defer(task, failure);
            if (decision == RetryDecision.FINISHED) {
                deliver(task, attempt.samples());
            }
            return decision == RetryDecision.CANCELLED;
        }
        List<PointSample> samples = attempt.samples();
        int badCount = 0;
        for (PointSample sample : samples) {
            if (sample.quality() == PointSample.Quality.BAD) {
                badCount++;
                log.warn("设备 {} 任务 {} 点位 {} 采集失败，类型 {}，{}", task.deviceId, task.taskId, sample.pointId(),
                        sample.failureType(), sample.failureReason());
            }
        }
        resetBackoff(task, badCount == 0);
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        log.debug("自动采集完成，设备 {}，任务 {}，耗时 {} ms，样本数 {}，异常数 {}", task.deviceId, task.taskId, elapsedMs, samples.size(),
                badCount);
        deliver(task, samples);
        return true;
    }

    private void traceAttempt(Trigger trigger, long actualMs, long startNanos, CollectionAttempt attempt) {
        long durationUs = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - startNanos);
        Registration task = trigger.task();
        if (METRICS.isDebugEnabled()) {
            METRICS.debug("采集指标,POLL,{},{},{},{},{}", task.deviceId, task.taskId, trigger.retryNumber(), durationUs,
                    attempt == null ? "ERROR" : attempt.pollResult());
        }
        if (log.isDebugEnabled()) {
            String status = attempt == null
                    ? "ERROR"
                    : attempt.failure() == null ? "COMPLETED" : attempt.failure().getKind().name();
            log.debug("采集执行,{},{},{},{},{},{},{},{}", task.deviceId, task.taskId, task.intervalMs,
                    trigger.planned().toEpochMilli(), trigger.retryNumber(), actualMs, durationUs, status);
        }
    }

    private static boolean isCommunicationFailure(ProtocolException failure) {
        return switch (failure.getKind()) {
            case CONNECTION, TIMEOUT, COMMUNICATION -> true;
            case DEVICE_RESPONSE, INVALID_RESPONSE -> false;
        };
    }

    private void deliver(Registration task, List<PointSample> samples) {
        try {
            // 在调度锁与设备锁之外交付。接收器故障不能引发设备重新采集。
            sink.accept(samples);
        } catch (RuntimeException exception) {
            log.error("设备 {} 任务 {} 的 {} 条样本交付失败", task.deviceId, task.taskId, samples.size(), exception);
        }
    }

    private synchronized void resetBackoff(Registration task, boolean success) {
        if (!current(task)) {
            return;
        }
        Backoff previous = backoffs.remove(task.deviceId);
        if (previous != null && success) {
            log.info("设备 {} 通信恢复，任务 {} 采集成功，清除退避", task.deviceId, task.taskId);
        }
    }

    private enum RetryDecision {
        CANCELLED, SCHEDULED, FINISHED
    }

    private synchronized RetryDecision defer(Registration task, ProtocolException failure) {
        if (!current(task)) {
            return RetryDecision.CANCELLED;
        }
        pendingByDevice.get(task.deviceId).clear();
        Backoff previous = backoffs.get(task.deviceId);
        long delayMs = previous == null
                ? properties.getInitialBackoffMs()
                : Math.min(previous.delayMs * 2, properties.getMaxBackoffMs());
        // 跨轮保留设备的连续失败退避时间，每轮单独计算任务的额外尝试次数。
        int used = previous != null && previous.retry != null ? previous.retryNumber : 0;
        Instant resumeAt = timer.getClock().instant().plusMillis(delayMs);
        int nextRetry = used < task.retryCount ? used + 1 : 0;
        Backoff next = new Backoff(task, delayMs, resumeAt, nextRetry);
        backoffs.put(task.deviceId, next);
        log.warn("设备 {} 任务 {} 采集失败，类型 {}，{}，已重试 {}/{} 次，退避 {} ms", task.deviceId, task.taskId, failure.getKind(),
                failure.getMessage(), used, task.retryCount, delayMs);
        if (nextRetry > 0) {
            try {
                next.retry = timer.schedule(() -> retry(next), resumeAt);
            } catch (RejectedExecutionException exception) {
                log.warn("重试调度被拒绝，设备 {} 将在退避结束后等待正常周期", task.deviceId);
            }
        }
        return next.retry == null ? RetryDecision.FINISHED : RetryDecision.SCHEDULED;
    }

    @PreDestroy
    synchronized void stop() {
        closed = true;
        configLoader.shutdownNow();
        for (Registration task : registrations.values()) {
            task.future.cancel(false);
        }
        registrations.clear();
        backoffs.values().forEach(Backoff::cancel);
        backoffs.clear();
        pendingByDevice.clear();
    }

    @RequiredArgsConstructor
    private static final class Registration {
        private final long taskId;
        private final long deviceId;
        private final int intervalMs;
        private final int retryCount;
        private Instant nextRun;
        private ScheduledFuture<?> future;
    }

    /**
     * 合并重复触发时保留首个到期时刻，以测量真实排队时间。
     *
     * @param task 触发时的任务注册信息
     * @param planned 本次计划开始时刻
     * @param retryNumber 正常周期为 0，额外重试从 1 开始
     */
    private record Trigger(Registration task, Instant planned, int retryNumber) {
    }

    @RequiredArgsConstructor
    private static final class Backoff {
        private final Registration owner;
        private final long delayMs;
        private final Instant resumeAt;
        private final int retryNumber;
        // 非空表示已安排的重试仍待执行或正在执行，直到本次采集返回。
        private ScheduledFuture<?> retry;

        private void cancel() {
            if (retry != null) {
                retry.cancel(false);
            }
        }
    }
}
