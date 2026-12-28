package com.maxqiu.iotlab.server.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;

import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.mockito.invocation.InvocationOnMock;

import com.maxqiu.iotlab.protocol.ProtocolException;
import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.properties.CollectionProperties;
import com.maxqiu.iotlab.server.telemetry.PointSample;
import com.maxqiu.iotlab.server.telemetry.PointSampleSink;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** 分开推进定时回调和工作队列，精确复现改频、停用时仍有旧回调在途的情况。 */
class CollectionSchedulerTest {
    private final TaskScheduler timer = mock(TaskScheduler.class);
    private final ThreadPoolTaskExecutor workers = mock(ThreadPoolTaskExecutor.class);
    private final MeterReadService reader = mock(MeterReadService.class);
    private final IotCollectTaskService tasks = mock(IotCollectTaskService.class);
    private final CollectionProperties properties = new CollectionProperties();
    private final PointSampleSink sink = mock(PointSampleSink.class);
    private final CollectionScheduler scheduler = new CollectionScheduler(properties, tasks, reader, timer, workers,
            sink, mock(IotDeviceService.class));
    private final CollectionAttempt success = new CollectionAttempt(
            List.of(PointSample.good(1L, 101L, true, "01", LocalDateTime.of(1970, 1, 1, 0, 0))), null);
    private final List<Runnable> ticks = new ArrayList<>();
    private final List<ScheduledFuture<?>> handles = new ArrayList<>();
    private final List<Runnable> retries = new ArrayList<>();
    private final List<Instant> retryTimes = new ArrayList<>();
    private final List<ScheduledFuture<?>> retryHandles = new ArrayList<>();
    private final Queue<Runnable> jobs = new ArrayDeque<>();

    @BeforeEach
    void captureCallbacks() {
        setTime(0);
        when(reader.collect(anyLong())).thenReturn(success);
        doAnswer((InvocationOnMock call) -> {
            ScheduledFuture<?> handle = mock(ScheduledFuture.class);
            retryHandles.add(handle);
            retries.add(call.getArgument(0));
            retryTimes.add(call.getArgument(1));
            return handle;
        }).when(timer).schedule(any(Runnable.class), any(Instant.class));
        doAnswer((InvocationOnMock call) -> {
            ScheduledFuture<?> handle = mock(ScheduledFuture.class);
            handles.add(handle);
            ticks.add(call.getArgument(0));
            return handle;
        }).when(timer).scheduleAtFixedRate(any(Runnable.class), any(Instant.class), any(Duration.class));
        doAnswer((InvocationOnMock call) -> {
            jobs.add(call.getArgument(0));
            return null;
        }).when(workers).execute(any(Runnable.class));
    }

    private static CollectionAttempt failed(ProtocolException.Kind kind) {
        PointSample sample = PointSample.bad(1L, 101L, null, LocalDateTime.of(1970, 1, 1, 0, 0),
                PointSample.FailureType.valueOf(kind.name()), "模拟读取失败");
        return new CollectionAttempt(List.of(sample), new ProtocolException(kind, "模拟读取失败", null));
    }

    private void setTime(long millis) {
        when(timer.getClock()).thenReturn(Clock.fixed(Instant.EPOCH.plusMillis(millis), ZoneOffset.UTC));
    }

    @AfterEach
    void stop() {
        scheduler.stop();
    }

    @Test
    void reschedulesOnlyChangedPeriodsAndIgnoresCancelledCallbacks() {
        scheduler.reconcile(List.of(task(10, 1, 1000)));
        scheduler.reconcile(List.of(task(10, 1, 1000)));
        assertEquals(1, ticks.size());
        ticks.getFirst().run();
        scheduler.reconcile(List.of(task(10, 1, 200)));
        verify(handles.getFirst()).cancel(false);
        verify(timer).scheduleAtFixedRate(any(Runnable.class), eq(Instant.EPOCH.plusMillis(200)),
                eq(Duration.ofMillis(200)));
        ticks.getFirst().run();
        jobs.remove().run();
        verifyNoInteractions(reader);
        ticks.getLast().run();
        jobs.remove().run();
        verify(reader).collect(10L);
        scheduler.reconcile(List.of());
        verify(handles.getLast()).cancel(false);
        ticks.getLast().run();
        assertTrue(jobs.isEmpty());
    }

    @Test
    void coalescesBusyTaskAndKeepsOtherDueTasksInArrivalOrder() {
        scheduler.reconcile(List.of(task(10, 1, 200), task(11, 1, 5000), task(12, 2, 500)));
        when(reader.collect(10L)).thenAnswer((InvocationOnMock call) -> {
            ticks.get(1).run();
            for (int i = 0; i < 100; i++) {
                ticks.getFirst().run();
            }
            ticks.get(2).run();
            assertEquals(1, jobs.size(), "同设备的到期任务不能重复占用工作线程");
            return success;
        }).thenReturn(success);
        ticks.getFirst().run();
        jobs.remove().run();
        assertEquals(2, jobs.size());
        jobs.remove().run();
        jobs.remove().run();
        InOrder order = inOrder(reader);
        order.verify(reader).collect(10L);
        order.verify(reader).collect(12L);
        order.verify(reader).collect(11L);
        order.verify(reader).collect(10L);
        order.verifyNoMoreInteractions();
        assertTrue(jobs.isEmpty());
    }

    @Test
    void pollResultRequiresAllPointsToBeGood() {
        PointSample bad = PointSample.bad(1, 102, "FF FF", LocalDateTime.now(), PointSample.FailureType.DECODE, "数值无效");
        CollectionAttempt partial = new CollectionAttempt(List.of(success.samples().getFirst(), bad), null);
        assertEquals("GOOD", success.pollResult());
        assertEquals("DECODE", partial.pollResult());
        assertEquals("TIMEOUT", failed(ProtocolException.Kind.TIMEOUT).pollResult());
        assertEquals("EMPTY", new CollectionAttempt(List.of(), null).pollResult());
    }

    @Test
    void rejectsOverloadWithoutBlockingFutureRunsAndIsolatesReadErrors() {
        doThrow(new RejectedExecutionException()).doAnswer((InvocationOnMock call) -> {
            jobs.add(call.getArgument(0));
            return null;
        }).when(workers).execute(any(Runnable.class));
        scheduler.reconcile(List.of(task(10, 1, 1000), task(11, 1, 2000)));
        when(reader.collect(10L)).thenReturn(failed(ProtocolException.Kind.DEVICE_RESPONSE)).thenReturn(success);
        ticks.getFirst().run();
        assertTrue(jobs.isEmpty());
        ticks.getFirst().run();
        ticks.getLast().run();
        jobs.remove().run();
        verify(reader).collect(11L);
        ticks.getFirst().run();
        jobs.remove().run();
        verify(reader, times(2)).collect(10L);
    }

    @Test
    void deliversOnlyTheLastAttemptWhenRetriesAreExhausted() {
        scheduler.reconcile(List.of(task(10, 1, 100, 1)));
        CollectionAttempt first = failed(ProtocolException.Kind.CONNECTION);
        CollectionAttempt last = failed(ProtocolException.Kind.TIMEOUT);
        when(reader.collect(10L)).thenReturn(first, last, success);
        ticks.getFirst().run();
        jobs.remove().run();
        verifyNoInteractions(sink);
        setTime(500);
        retries.getFirst().run();
        jobs.remove().run();
        verify(sink).accept(last.samples());
        setTime(1500);
        ticks.getFirst().run();
        jobs.remove().run();
        verify(sink).accept(success.samples());
        verifyNoMoreInteractions(sink);
    }

    @Test
    void receiverFailureDoesNotCauseAnotherReadOrBlockOtherTasks() {
        scheduler.reconcile(List.of(task(10, 1, 100, 2), task(11, 1, 100)));
        doThrow(new IllegalStateException("接收失败")).doNothing().when(sink).accept(success.samples());
        ticks.forEach(Runnable::run);
        jobs.remove().run();
        verify(reader).collect(10L);
        verify(reader).collect(11L);
        verify(sink, times(2)).accept(success.samples());
        assertTrue(jobs.isEmpty());
        assertTrue(retries.isEmpty());
    }

    @Test
    void capsBackoffAcrossRoundsAndResetsDelayOnlyAfterRecovery() {
        properties.setInitialBackoffMs(100);
        properties.setMaxBackoffMs(350);
        scheduler.reconcile(List.of(task(10, 1, 50, 2)));
        CollectionAttempt timeout = failed(ProtocolException.Kind.TIMEOUT);
        when(reader.collect(10L)).thenReturn(timeout, timeout, timeout, timeout).thenReturn(success)
                .thenReturn(timeout);

        ticks.getFirst().run();
        jobs.remove().run();
        assertEquals(Instant.EPOCH.plusMillis(100), retryTimes.getFirst());
        setTime(100);
        retries.getFirst().run();
        jobs.remove().run();
        assertEquals(Instant.EPOCH.plusMillis(300), retryTimes.getLast());
        setTime(300);
        retries.getLast().run();
        jobs.remove().run();
        assertEquals(2, retries.size(), "每轮最多两次额外尝试");
        setTime(649);
        ticks.getFirst().run();
        assertTrue(jobs.isEmpty());
        setTime(650);
        ticks.getFirst().run();
        jobs.remove().run();
        assertEquals(Instant.EPOCH.plusMillis(1000), retryTimes.getLast(), "新一轮仍受设备退避上限保护");
        setTime(1000);
        retries.getLast().run();
        jobs.remove().run();
        assertTrue(jobs.isEmpty(), "恢复时不补跑过期轮次");
        ticks.getFirst().run();
        jobs.remove().run();
        assertEquals(Instant.EPOCH.plusMillis(1100), retryTimes.getLast());
        verify(reader, times(6)).collect(10L);
    }

    @Test
    void suppressesSameDeviceBatchAndPendingTicksWithoutBlockingOtherDevices() {
        scheduler.reconcile(List.of(task(10, 1, 100, 1), task(11, 1, 200), task(12, 2, 100)));
        when(reader.collect(10L)).thenAnswer((InvocationOnMock call) -> {
            ticks.get(1).run();
            return failed(ProtocolException.Kind.CONNECTION);
        }).thenReturn(success);
        ticks.getFirst().run();
        ticks.get(1).run();
        jobs.remove().run();
        ticks.forEach(Runnable::run);
        assertEquals(1, jobs.size());
        jobs.remove().run();
        verify(reader).collect(12L);
        verify(reader, never()).collect(11L);
        setTime(500);
        ticks.get(1).run();
        assertTrue(jobs.isEmpty(), "到达重试时间时其他任务不能抢先重连");
        retries.getFirst().run();
        ticks.getFirst().run();
        jobs.remove().run();
        assertTrue(jobs.isEmpty());
        ticks.get(1).run();
        jobs.remove().run();
        verify(reader).collect(11L);
        verify(reader, times(2)).collect(10L);
    }

    @Test
    void zeroRetriesWaitsForRegularTickAfterCooldown() {
        scheduler.reconcile(List.of(task(10, 1, 100)));
        when(reader.collect(10L)).thenReturn(failed(ProtocolException.Kind.COMMUNICATION)).thenReturn(success);
        ticks.getFirst().run();
        jobs.remove().run();
        assertTrue(retries.isEmpty());
        setTime(499);
        ticks.getFirst().run();
        assertTrue(jobs.isEmpty());
        setTime(500);
        ticks.getFirst().run();
        jobs.remove().run();
        verify(reader, times(2)).collect(10L);
    }

    @ParameterizedTest
    @EnumSource(value = ProtocolException.Kind.class, names = {"DEVICE_RESPONSE", "INVALID_RESPONSE"})
    void stopsRetryingProtocolErrorsAndResumesNormalTicks(ProtocolException.Kind kind) {
        scheduler.reconcile(List.of(task(10, 1, 100, 3)));
        when(reader.collect(10L)).thenReturn(failed(ProtocolException.Kind.TIMEOUT)).thenReturn(failed(kind))
                .thenReturn(success);
        ticks.getFirst().run();
        jobs.remove().run();
        retries.getFirst().run();
        jobs.remove().run();
        assertEquals(1, retries.size());
        ticks.getFirst().run();
        jobs.remove().run();
        verify(reader, times(3)).collect(10L);
    }

    @Test
    void cancelsObsoleteRetriesEvenWhenCallbacksAreAlreadyQueued() {
        when(reader.collect(10L)).thenReturn(failed(ProtocolException.Kind.COMMUNICATION));
        scheduler.reconcile(List.of(task(10, 1, 100, 1)));
        ticks.getFirst().run();
        jobs.remove().run();
        scheduler.reconcile(List.of(task(10, 1, 100, 1)));
        assertEquals(1, ticks.size(), "定期刷新不重置退避");
        scheduler.reconcile(List.of(task(10, 1, 100, 2)));
        verify(retryHandles.getFirst()).cancel(false);
        retries.getFirst().run();
        assertTrue(jobs.isEmpty());
        ticks.getLast().run();
        jobs.remove().run();
        retries.getLast().run();
        scheduler.onConnectionChanged(new DeviceConnectionChanged(1L));
        jobs.remove().run();
        verify(reader, times(2)).collect(10L);
        scheduler.reconcile(List.of(task(10, 1, 100, 2)));
        ticks.getLast().run();
        jobs.remove().run();
        scheduler.stop();
        verify(retryHandles.getLast()).cancel(false);
        retries.getLast().run();
        assertTrue(jobs.isEmpty());
    }

    @Test
    void rejectedRetryDoesNotDisableFutureTicks() {
        scheduler.reconcile(List.of(task(10, 1, 100, 1)));
        when(reader.collect(10L)).thenReturn(failed(ProtocolException.Kind.TIMEOUT)).thenReturn(success);
        ticks.getFirst().run();
        jobs.remove().run();
        doThrow(new RejectedExecutionException()).doAnswer((InvocationOnMock call) -> {
            jobs.add(call.getArgument(0));
            return null;
        }).when(workers).execute(any(Runnable.class));
        setTime(500);
        retries.getFirst().run();
        assertTrue(jobs.isEmpty());
        ticks.getFirst().run();
        jobs.remove().run();
        verify(reader, times(2)).collect(10L);
    }

    @Test
    void shutdownDiscardsQueuedWorkAndPreventsReregistration() {
        scheduler.reconcile(List.of(task(10, 1, 1000)));
        ticks.getFirst().run();
        scheduler.stop();
        jobs.remove().run();
        ticks.getFirst().run();
        scheduler.reconcile(List.of(task(11, 1, 500)));
        assertEquals(1, ticks.size());
        verify(handles.getFirst()).cancel(false);
        verifyNoInteractions(reader);
        assertTrue(jobs.isEmpty());
    }

    @Test
    void disabledSchedulerDoesNotLoadDatabaseOrRegisterTimers() {
        properties.setEnabled(false);
        scheduler.start();
        scheduler.requestRefresh();
        verifyNoInteractions(tasks, timer, workers);
    }

    private static IotCollectTask task(long taskId, long deviceId, int intervalMs) {
        return task(taskId, deviceId, intervalMs, 0);
    }

    private static IotCollectTask task(long taskId, long deviceId, int intervalMs, int retryCount) {
        IotCollectTask task = new IotCollectTask();
        task.setId(taskId);
        task.setDeviceId(deviceId);
        task.setIntervalMs(intervalMs);
        task.setRetryCount(retryCount);
        return task;
    }
}
