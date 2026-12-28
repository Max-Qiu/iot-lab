package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestConstructor;

import org.junit.jupiter.api.Test;

import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.properties.CollectionProperties;
import com.maxqiu.iotlab.server.telemetry.PointSample;

import lombok.RequiredArgsConstructor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 只手动注册开发库示例任务，避免测试自动访问库中其他设备。 */
@SpringBootTest(properties = "iot.collection.enabled=false")
@DirtiesContext
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@RequiredArgsConstructor
class PointSampleIT {
    private final CollectionProperties properties;
    private final IotCollectTaskService tasks;
    private final IotDeviceService devices;
    private final MeterReadService reader;
    private final TaskScheduler timer;
    private final ThreadPoolTaskExecutor workers;

    @Test
    void receivesTwoRoundsFromSimulatedMeter() throws InterruptedException {
        BlockingQueue<List<PointSample>> received = new ArrayBlockingQueue<>(2);
        CollectionScheduler scheduler = new CollectionScheduler(properties, tasks, reader, timer, workers,
                received::add, devices);
        try {
            IotCollectTask task = tasks.requireTask(10L);
            scheduler.reconcile(List.of(task));
            List<PointSample> first = received.poll(6, TimeUnit.SECONDS);
            List<PointSample> second = received.poll(6, TimeUnit.SECONDS);
            assertNotNull(first);
            assertNotNull(second);
            for (List<PointSample> batch : List.of(first, second)) {
                assertEquals(List.of(101L, 102L), batch.stream().map(PointSample::pointId).toList());
                assertEquals("08 9D", batch.getFirst().raw());
                assertEquals("02 0B", batch.getLast().raw());
                assertEquals(0, new BigDecimal("220.5").compareTo((BigDecimal) batch.getFirst().value()));
                assertEquals(0, new BigDecimal("5.23").compareTo((BigDecimal) batch.getLast().value()));
                assertEquals(batch.getFirst().collectedAt(), batch.getLast().collectedAt());
                for (PointSample sample : batch) {
                    assertEquals(1L, sample.deviceId());
                    assertEquals(PointSample.Quality.GOOD, sample.quality());
                    assertNull(sample.failureReason());
                }
            }
            assertNotEquals(first.getFirst().sampleId(), second.getFirst().sampleId());
        } finally {
            scheduler.stop();
        }
    }
}
