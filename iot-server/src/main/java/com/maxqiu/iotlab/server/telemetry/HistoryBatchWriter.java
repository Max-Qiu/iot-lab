package com.maxqiu.iotlab.server.telemetry;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Component;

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
    private static final PendingSample STOP = new PendingSample(null, 0);

    private final HistoryProperties properties;
    private final PointHistoryStore history;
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
            log.warn("历史写入已停止，丢弃 {} 条样本", samples.size());
            return;
        }
        long enqueuedNanos = System.nanoTime();
        int accepted = 0;
        for (PointSample sample : samples) {
            if (!queue.offer(new PendingSample(sample, enqueuedNanos))) {
                log.warn("历史队列已满，丢弃 {} 条样本，首条丢弃样本 ID {}", samples.size() - accepted, sample.sampleId());
                return;
            }
            accepted++;
        }
    }

    private void consume() {
        try {
            while (!aborted) {
                PendingSample first = accepting ? queue.take() : queue.poll();
                if (first == null || first == STOP) {
                    return;
                }
                List<PointSample> batch = collectBatch(first);
                try {
                    history.writeBatch(batch);
                } catch (RuntimeException exception) {
                    log.error("历史写入失败，丢弃本批 {} 条样本，首条样本 ID {}",
                            batch.size(), first.sample().sampleId(), exception);
                }
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            log.warn("历史写入线程被中断，未写入的样本可能丢失", exception);
        }
    }

    private List<PointSample> collectBatch(PendingSample first) throws InterruptedException {
        List<PointSample> batch = new ArrayList<>();
        batch.add(first.sample());
        // 用单调时钟计算首条样本的剩余等待时间。前一批写库耗时也计入等待，后续样本不重置期限。
        long maxWaitNanos = TimeUnit.MILLISECONDS.toNanos(properties.getMaxWaitMs());
        while (batch.size() < properties.getBatchSize()) {
            long remainingNanos = maxWaitNanos - (System.nanoTime() - first.enqueuedNanos());
            PendingSample next = accepting && remainingNanos > 0
                    ? queue.poll(remainingNanos, TimeUnit.NANOSECONDS) : queue.poll();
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
