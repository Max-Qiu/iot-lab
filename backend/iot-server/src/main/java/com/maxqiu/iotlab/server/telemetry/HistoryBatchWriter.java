package com.maxqiu.iotlab.server.telemetry;

import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.stereotype.Component;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.maxqiu.iotlab.server.properties.HistoryProperties;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 多个采集线程只负责入队，由一个后台线程按入队顺序跨轮合批。 */
@Component
@RequiredArgsConstructor
@Slf4j
public class HistoryBatchWriter {
    private static final Logger METRICS = LoggerFactory.getLogger("iot.metrics");
    private static final PendingSample STOP = new PendingSample(null, 0);

    private final HistoryProperties properties;
    private final PointHistoryStore history;
    private final CountDownLatch stopping = new CountDownLatch(1);
    private BlockingQueue<PendingSample> queue;
    private Thread worker;
    private volatile boolean accepting;
    private volatile boolean aborted;

    @PostConstruct
    void start() {
        queue = new ArrayBlockingQueue<>(properties.getQueueCapacity());
        accepting = true;
        worker = Thread.ofPlatform().daemon().name("iot-history-writer").start(this::consume);
    }

    /** 与关闭操作互斥，保证停止标记之后不再有新样本。队列满时保留已接收的前缀。 */
    public synchronized void enqueue(List<PointSample> samples) {
        if (samples.isEmpty()) {
            return;
        }
        if (!accepting) {
            traceQueue(samples.size());
            log.warn("历史写入已停止，丢弃 {} 条样本", samples.size());
            return;
        }
        long enqueuedNanos = System.nanoTime();
        int accepted = 0;
        for (PointSample sample : samples) {
            if (!queue.offer(new PendingSample(sample, enqueuedNanos))) {
                // offer 失败时队列已满，稍后读取 size 可能已经有消费者取走样本。
                METRICS.debug("采集指标,HISTORY,{},{}", properties.getQueueCapacity(), samples.size() - accepted);
                log.warn("历史队列已满，丢弃 {} 条样本，首条丢弃样本 ID {}", samples.size() - accepted, sample.sampleId());
                return;
            }
            accepted++;
        }
        traceQueue(0);
    }

    private void traceQueue(int dropped) {
        if (!METRICS.isDebugEnabled()) {
            return;
        }
        if (accepting) {
            METRICS.debug("采集指标,HISTORY,{},{}", queue.size(), dropped);
        } else if (dropped > 0) {
            // 关闭时队列可能含有唤醒标记，只记录丢弃数。
            METRICS.debug("采集指标,HISTORY,,{}", dropped);
        }
    }

    private void consume() {
        try {
            while (!aborted) {
                PendingSample first = accepting ? queue.take() : queue.poll();
                if (first == null || first == STOP) {
                    return;
                }
                writeWithRetry(collectBatch(first));
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            log.warn("历史写入线程被中断，未写入的样本可能丢失", exception);
        }
    }

    /** 只占用历史线程的一批内存，保留顺序、原始样本 ID 和时间。数据库已提交但回执丢失时仍可幂等重发。 */
    private void writeWithRetry(List<PointSample> batch) throws InterruptedException {
        int retries = 0;
        long delayMs = properties.getInitialBackoffMs();
        while (!aborted) {
            try {
                history.writeBatch(batch);
            } catch (RuntimeException exception) {
                if (!accepting || retries >= properties.getRetryCount() || !retryable(exception)) {
                    traceQueue(batch.size());
                    log.error("历史写入失败，已重试 {} 次，放弃 {} 条，首条样本 ID {}", retries, batch.size(), batch.getFirst().sampleId(),
                            exception);
                    return;
                }
                log.warn("历史写入暂时失败，{} ms 后重试第 {} 次，本批 {} 条，首条样本 ID {}", delayMs, retries + 1, batch.size(),
                        batch.getFirst().sampleId(), exception);
                // 正常关闭会提前唤醒退避中的批次，允许最后一次写入，不再开启新一轮退避。
                stopping.await(delayMs, TimeUnit.MILLISECONDS);
                if (aborted) {
                    return;
                }
                retries++;
                METRICS.debug("存储指标,RETRY,{},{},{}", retries, batch.size(), batch.getFirst().sampleId());
                delayMs = Math.min(delayMs * 2, properties.getMaxBackoffMs());
                continue;
            }
            traceQueue(0);
            if (retries > 0) {
                log.info("历史写入恢复，重试 {} 次后确认 {} 条，首条样本 ID {}", retries, batch.size(), batch.getFirst().sampleId());
                METRICS.debug("存储指标,RECOVERED,{},{},{}", retries, batch.size(), batch.getFirst().sampleId());
            }
            return;
        }
    }

    private static boolean retryable(Throwable failure) {
        // MyBatis 可能包装取连接失败。只放行可恢复异常，约束、语法和样本转换错误直接报告。
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof TransientDataAccessException || cause instanceof RecoverableDataAccessException
                    || cause instanceof CannotGetJdbcConnectionException || cause instanceof SQLTransientException
                    || cause instanceof SQLRecoverableException) {
                return true;
            }
            if (cause instanceof SQLException sql && sql.getSQLState() != null && sql.getSQLState().startsWith("08")) {
                return true;
            }
        }
        return false;
    }

    private List<PointSample> collectBatch(PendingSample first) throws InterruptedException {
        List<PointSample> batch = new ArrayList<>();
        batch.add(first.sample());
        // 用单调时钟计算首条样本的剩余等待时间。前一批写库耗时也计入等待，后续样本不重置期限。
        long maxWaitNanos = TimeUnit.MILLISECONDS.toNanos(properties.getMaxWaitMs());
        while (batch.size() < properties.getBatchSize()) {
            long remainingNanos = maxWaitNanos - (System.nanoTime() - first.enqueuedNanos());
            PendingSample next = accepting && remainingNanos > 0
                    ? queue.poll(remainingNanos, TimeUnit.NANOSECONDS)
                    : queue.poll();
            if (next == null || next == STOP) {
                break;
            }
            batch.add(next.sample());
        }
        return batch;
    }

    @PreDestroy
    public void stop() {
        synchronized (this) {
            if (!accepting) {
                return;
            }
            accepting = false;
            stopping.countDown();
            // 唤醒正在等首条或等凑批的线程。队列满时已有可取样本，排空后直接退出。
            queue.offer(STOP);
        }
        try {
            worker.join(properties.getShutdownTimeoutMs());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            log.warn("等待历史写入结束时被中断", exception);
        }
        if (worker.isAlive()) {
            aborted = true;
            worker.interrupt();
            log.warn("历史写入未在关闭期限内结束，尚未写入的样本可能丢失");
        }
    }

    /**
     * @param sample 原始采集样本，仅停止标记为空
     * @param enqueuedNanos 入队时的单调时钟读数，单位纳秒
     */
    private record PendingSample(PointSample sample, long enqueuedNanos) {
    }
}
