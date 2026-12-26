package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestConstructor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.maxqiu.iotlab.server.dto.CollectTaskRequest;
import com.maxqiu.iotlab.server.dto.DeviceRequest;
import com.maxqiu.iotlab.server.dto.PointRequest;
import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.entity.IotPoint;
import com.maxqiu.iotlab.server.service.TelemetryQueryService.PointReading;
import com.maxqiu.iotlab.server.telemetry.HistoryBatchWriter;
import com.maxqiu.iotlab.server.telemetry.LatestPointValue;
import com.maxqiu.iotlab.server.telemetry.LatestPointValue.Quality;
import com.maxqiu.iotlab.server.telemetry.PointHistoryStore;
import com.maxqiu.iotlab.server.telemetry.PointSample;
import com.maxqiu.iotlab.server.telemetry.RedisKeys;

import lombok.RequiredArgsConstructor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 退避长于五个周期，验证没有新样本时查询结果仍会过期。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {"iot.collection.enabled=false",
        "iot.collection.initial-backoff-ms=3000", "iot.history.max-wait-ms=100"})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@RequiredArgsConstructor
@DirtiesContext
class CollectionLatestIT {
    private final CollectionScheduler scheduler;
    private final ThreadPoolTaskExecutor workers;
    private final HistoryBatchWriter writer;
    private final IotDeviceService devices;
    private final IotCollectTaskService tasks;
    private final IotPointService points;
    private final ConfigurationDeletionService deletion;
    private final TelemetryQueryService queries;
    private final PointHistoryStore history;
    private final StringRedisTemplate redis;
    private final JdbcTemplate jdbc;
    private IotDevice device;
    private IotCollectTask task;
    private IotPoint point;

    @Test
    void retainsVoltageDuringTimeoutAndRecoversAfterBackoff() throws Exception {
        try (TestMeter meter = new TestMeter()) {
            DeviceRequest request = new DeviceRequest("W4_" + UUID.randomUUID(), "最新值测试电表", "METER", "127.0.0.1",
                    meter.start(), 1, (byte) 1);
            device = devices.saveDevice(null, request);
            task = tasks.createTask(new CollectTaskRequest(device.getId(), "电压采集", 400, 300, 0, (byte) 1));
            point = points.createPoint(device.getId(), new PointRequest("VOLTAGE", "电压", task.getId(), 3, 0, "UINT16",
                    "ABCD", new BigDecimal("0.1"), BigDecimal.ZERO, "V", (byte) 1, (byte) 0));
            assertThat(read().latest()).isNull();
            scheduler.reconcile(List.of(task));
            LatestPointValue good = awaitQuality(Quality.GOOD);
            assertThat(good.numericValue()).isEqualByComparingTo("220.5");

            meter.interruptNextRead();
            LatestPointValue bad = awaitQuality(Quality.BAD);
            assertThat(bad.lastGoodValue()).isEqualTo(good.lastGoodValue());
            assertThat(bad.lastGoodAtMs()).isGreaterThanOrEqualTo(good.lastGoodAtMs());
            assertThat(bad.lastAttemptAtMs()).isGreaterThan(bad.lastGoodAtMs());
            assertThat(bad.failureType()).isEqualTo(PointSample.FailureType.TIMEOUT);
            assertThat(awaitQuality(Quality.STALE)).isEqualTo(bad);

            meter.start();
            LatestPointValue recovered = awaitQuality(Quality.GOOD);
            assertThat(recovered.lastGoodAtMs()).isGreaterThan(bad.lastAttemptAtMs());
            assertThat(recovered.failureType()).isNull();
            // 历史线程独立提交，等到恢复样本落库后核对。STALE 仅在查询时计算。
            LocalDateTime end = LocalDateTime.ofInstant(Instant.ofEpochMilli(recovered.lastAttemptAtMs() + 1),
                    ZoneId.systemDefault());
            await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
                List<PointSample> samples = history.findByPoint(point.getId(), LocalDateTime.of(1970, 1, 1, 0, 0), end,
                        0, 20);
                assertThat(samples).extracting(PointSample::quality).containsSubsequence(PointSample.Quality.GOOD,
                        PointSample.Quality.BAD, PointSample.Quality.GOOD);
            });
        }
    }

    private PointReading read() {
        return queries.latestForDevice(device.getId()).getFirst();
    }

    private LatestPointValue awaitQuality(Quality quality) {
        PointReading reading = await().atMost(8, TimeUnit.SECONDS).until(this::read,
                (PointReading result) -> result.quality() == quality);
        return reading.latest();
    }

    @AfterEach
    void cleanUp() {
        scheduler.stop();
        workers.shutdown();
        writer.stop();
        if (point != null) {
            jdbc.update("DELETE FROM iot_point_history WHERE device_id = ? AND point_id = ?", device.getId(),
                    point.getId());
            points.deletePoint(point.getId());
        }
        if (task != null) {
            deletion.deleteTask(task.getId());
        }
        if (device != null) {
            deletion.deleteDevice(device.getId());
            if (point != null) {
                redis.opsForHash().delete(RedisKeys.deviceLatest(device.getId()), point.getId().toString());
            }
        }
    }
}
