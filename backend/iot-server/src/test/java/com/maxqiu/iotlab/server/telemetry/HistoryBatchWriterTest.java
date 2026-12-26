package com.maxqiu.iotlab.server.telemetry;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.invocation.InvocationOnMock;

import com.maxqiu.iotlab.server.config.CollectionConfiguration;
import com.maxqiu.iotlab.server.properties.CollectionProperties;
import com.maxqiu.iotlab.server.properties.HistoryProperties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

@Timeout(10)
class HistoryBatchWriterTest {
    private final HistoryProperties properties = new HistoryProperties();
    private final PointHistoryStore history = mock(PointHistoryStore.class);
    private final HistoryBatchWriter writer = new HistoryBatchWriter(properties, history);
    private final BlockingQueue<List<PointSample>> writes = new LinkedBlockingQueue<>();
    private final PointSample first = sample(1);
    private final PointSample second = sample(2);
    private final PointSample third = sample(3);
    private final PointSample fourth = sample(4);

    private static PointSample sample(long pointId) {
        return PointSample.good(1, pointId, true, "01", LocalDateTime.of(1970, 1, 1, 0, 0));
    }

    @BeforeEach
    void recordWrites() {
        doAnswer((InvocationOnMock call) -> {
            writes.add(call.getArgument(0));
            return null;
        }).when(history).writeBatch(anyList());
    }

    private void start(int batchSize, int maxWaitMs) {
        properties.setBatchSize(batchSize);
        properties.setMaxWaitMs(maxWaitMs);
        writer.start();
    }

    @AfterEach
    void stop() {
        writer.stop();
    }

    @Test
    void combinesRoundsAndDrainsPartialBatchOnShutdown() throws InterruptedException {
        start(3, 60000);
        writer.enqueue(List.of());
        writer.enqueue(List.of(first, second));
        writer.enqueue(List.of(third, fourth));
        assertThat(writes.poll(2, TimeUnit.SECONDS)).containsExactly(first, second, third);
        assertThat(writes.poll(50, TimeUnit.MILLISECONDS)).isNull();
        writer.stop();
        writer.enqueue(List.of(first));
        assertThat(writes).containsExactly(List.of(fourth));
    }

    @Test
    void flushesPartialBatchWithoutAnotherArrival() throws InterruptedException {
        start(10, 200);
        writer.enqueue(List.of(first));
        assertThat(writes.poll(50, TimeUnit.MILLISECONDS)).isNull();
        assertThat(writes.poll(2, TimeUnit.SECONDS)).containsExactly(first);
    }

    @Test
    void subsequentSamplesDoNotResetDeadline() throws InterruptedException {
        start(1000, 200);
        writer.enqueue(List.of(first));
        long startNanos = System.nanoTime();
        List<PointSample> batch;
        do {
            batch = writes.poll(40, TimeUnit.MILLISECONDS);
            if (batch != null) {
                break;
            }
            writer.enqueue(List.of(second));
        } while (System.nanoTime() - startNanos < TimeUnit.SECONDS.toNanos(2));
        assertThat(batch).startsWith(first).contains(second);
    }

    @Test
    void springWaitsForInFlightCollectionBeforeDrainingHistory() throws Exception {
        properties.setMaxWaitMs(60000);
        Future<?> job;
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean(HistoryProperties.class, () -> properties);
            context.registerBean(PointHistoryStore.class, () -> history);
            context.register(CollectionProperties.class, CollectionConfiguration.class, HistoryBatchWriter.class);
            context.refresh();
            ThreadPoolTaskExecutor workers = context.getBean(ThreadPoolTaskExecutor.class);
            HistoryBatchWriter managedWriter = context.getBean(HistoryBatchWriter.class);
            job = workers.submit(() -> {
                // 模拟关闭开始时尚未返回的设备读数，等工作池不再接收新任务才交付。
                await().atMost(3, TimeUnit.SECONDS).until(workers.getThreadPoolExecutor()::isShutdown);
                managedWriter.enqueue(List.of(first));
            });
        }
        job.get(1, TimeUnit.SECONDS);
        assertThat(writes).containsExactly(List.of(first));
    }

    @Test
    void neverWaitsForStorageWhenQueueIsFull() throws InterruptedException {
        properties.setQueueCapacity(2);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer((InvocationOnMock call) -> {
            writes.add(call.getArgument(0));
            release.await();
            return null;
        }).when(history).writeBatch(anyList());
        start(1, 60000);
        try {
            writer.enqueue(List.of(first));
            assertThat(writes.poll(2, TimeUnit.SECONDS)).containsExactly(first);
            // 写入线程仍在等待，只有两个空位，最后一条应立即丢弃。
            writer.enqueue(List.of(second, third, fourth));
            assertThat(writes).isEmpty();
        } finally {
            release.countDown();
        }
        writer.stop();
        assertThat(writes).containsExactly(List.of(second), List.of(third));
    }

    @Test
    void skipsFailedBatchAndContinuesWithoutReplay() throws InterruptedException {
        doAnswer((InvocationOnMock call) -> {
            List<PointSample> batch = call.getArgument(0);
            writes.add(batch);
            if (batch.getFirst() == first) {
                throw new IllegalStateException("模拟历史写入失败");
            }
            return null;
        }).when(history).writeBatch(anyList());
        start(2, 60000);
        writer.enqueue(List.of(first, second, third, fourth));
        assertThat(writes.poll(2, TimeUnit.SECONDS)).containsExactly(first, second);
        assertThat(writes.poll(2, TimeUnit.SECONDS)).containsExactly(third, fourth);
        writer.stop();
        assertThat(writes).isEmpty();
    }

    @Test
    void interruptsBlockedWriteAfterShutdownDeadline() throws InterruptedException {
        properties.setShutdownTimeoutMs(100);
        CountDownLatch interrupted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer((InvocationOnMock call) -> {
            writes.add(call.getArgument(0));
            try {
                release.await();
            } catch (InterruptedException exception) {
                interrupted.countDown();
                Thread.currentThread().interrupt();
            }
            return null;
        }).when(history).writeBatch(anyList());
        start(1, 60000);
        try {
            writer.enqueue(List.of(first, second));
            assertThat(writes.poll(2, TimeUnit.SECONDS)).containsExactly(first);
            writer.stop();
            assertThat(interrupted.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(writes).isEmpty();
        } finally {
            release.countDown();
        }
    }
}
