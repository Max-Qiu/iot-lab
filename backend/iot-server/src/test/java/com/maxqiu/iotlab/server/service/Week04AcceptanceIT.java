package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestConstructor;
import org.springframework.web.client.RestClient;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import com.maxqiu.iotlab.server.dto.CollectTaskRequest;
import com.maxqiu.iotlab.server.dto.DeviceRequest;
import com.maxqiu.iotlab.server.dto.PointRequest;
import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.entity.IotPoint;
import com.maxqiu.iotlab.server.telemetry.HistoryBatchWriter;
import com.maxqiu.iotlab.server.telemetry.PointHistoryStore;
import com.maxqiu.iotlab.server.telemetry.PointMinuteStats;
import com.maxqiu.iotlab.server.telemetry.PointSample;
import com.maxqiu.iotlab.server.telemetry.PointSampleSink;
import com.maxqiu.iotlab.server.telemetry.RedisKeys;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 在本机随机端口访问真实 HTTP 服务。先固定样本对账，再让同一电表自动采集并断线恢复。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1", "iot.collection.enabled=false", "iot.history.max-wait-ms=100",
        "iot.collection.initial-backoff-ms=3000"
})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@DirtiesContext
@RequiredArgsConstructor
@Slf4j
class Week04AcceptanceIT {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private static final LocalDateTime FROM = LocalDateTime.parse("2025-12-31T23:59:00");
    private static final LocalDateTime TO = FROM.plus(60001, ChronoUnit.MILLIS);
    private static final int PAGE_SIZE = 2;
    private final IotDeviceService devices;
    private final IotCollectTaskService tasks;
    private final IotPointService points;
    private final ConfigurationDeletionService deletion;
    private final CollectionScheduler scheduler;
    private final ThreadPoolTaskExecutor workers;
    private final HistoryBatchWriter writer;
    private final PointSampleSink sink;
    private final PointHistoryStore history;
    private final JdbcTemplate jdbc;
    private final StringRedisTemplate redis;
    private RestClient http;
    private IotDevice device;
    private IotCollectTask task;
    private IotPoint point;

    @Test
    void reconcilesHistoryAndLiveReadings(@LocalServerPort int port) throws Exception {
        http = RestClient.create("http://127.0.0.1:" + port);
        try (TestMeter meter = new TestMeter()) {
            DeviceRequest request = new DeviceRequest("W4_" + UUID.randomUUID(), "第四周验收电表",
                    "METER", "127.0.0.1", meter.start(), 1, (byte) 1);
            device = devices.saveDevice(null, request);
            task = tasks.createTask(new CollectTaskRequest(device.getId(), "电压采集", 400, 300, 0, (byte) 1));
            point = points.createPoint(device.getId(), new PointRequest("VOLTAGE", "电压", task.getId(),
                    3, 0, "UINT16", "ABCD", new BigDecimal("0.1"), BigDecimal.ZERO, "V", (byte) 1, (byte) 0));
            assertThat(latest().required("quality").isNull()).isTrue();
            replayAndCheckPages();
            checkMinute();
            checkAutomaticCollection(meter);
        }
    }

    private void replayAndCheckPages() {
        PointSample first = voltage(0, 220);
        PointSample second = voltage(10000, 222);
        PointSample failed = timeout(20000);
        PointSample late = voltage(30000, 218);
        PointSample sameA = voltage(40123, 224);
        PointSample sameB = voltage(40123, 226);
        PointSample midnight = voltage(60000, 230);
        // 左界前 1 ms 和恰好位于右界的样本都应入库，但不能出现在本次历史查询中。
        sink.accept(List.of(voltage(-1, 210), first, second, failed, sameA, sameB, midnight, timeout(60001)));
        awaitRows(8);
        JsonNode before = latest();
        assertThat(before.required("value").asInt()).isEqualTo(230);
        assertThat(before.required("collectedAt").asString()).isEqualTo("2026-01-01 00:00:00.000");
        assertThat(before.required("lastAttemptAt").asString()).isEqualTo(TIME.format(TO));
        assertThat(before.required("lastQuality").asString()).isEqualTo("BAD");
        assertThat(page(1).required("total").asLong()).isEqualTo(6);
        sink.accept(List.of(first, late));
        awaitRows(9);
        assertThat(latest()).isEqualTo(before);
        checkLatestAgainstSql(before);
        log.info("第四周验收，重发首条并补入迟到读数后，历史共 {} 条，最后有效值 {}，有效时间 {}，最近尝试 {}",
                rowCount(), before.get("value"), before.get("collectedAt"), before.get("lastAttemptAt"));

        // 独立 SQL 一次读完，避免与被测接口共用分页、转换或时区处理逻辑。
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT sample_id, device_id, point_id, numeric_value, raw_value, quality,
                       collected_at,
                       failure_type, failure_reason
                FROM iot_point_history
                WHERE point_id = ? AND collected_at >= ? AND collected_at < ?
                ORDER BY collected_at DESC, id DESC
                """, point.getId(), FROM, TO);
        List<String> expected = List.of(midnight, sameB, sameA, late, failed, second, first).stream()
                .map(PointSample::sampleId).map(UUID::toString).toList();
        assertThat(rows).extracting((Map<String, Object> row) -> row.get("sample_id"))
                .containsExactlyElementsOf(expected);
        List<String> received = new ArrayList<>();
        // 四个有数据的页面之后再查一页，确认超出末页仍返回原总数。
        for (int pageNumber = 1; pageNumber <= 5; pageNumber++) {
            JsonNode response = page(pageNumber);
            assertThat(response.required("page").asInt()).isEqualTo(pageNumber);
            assertThat(response.required("size").asInt()).isEqualTo(PAGE_SIZE);
            assertThat(response.required("total").asInt()).isEqualTo(rows.size());
            JsonNode records = response.required("records");
            assertThat(records.size()).isEqualTo(Math.min(PAGE_SIZE, rows.size() - received.size()));
            for (JsonNode record : records) {
                checkRecord(record, rows.get(received.size()));
                received.add(record.required("sampleId").asString());
            }
            log.info("第四周验收，历史第 {} 页，{} 条，总数 {}，读数 {}",
                    pageNumber, records.size(), rows.size(), records.findValues("value"));
        }
        assertThat(received).doesNotHaveDuplicates().containsExactlyElementsOf(expected);
    }

    private void checkLatestAgainstSql(JsonNode reading) {
        // 最新值没有历史查询的右边界，需分别找出最后一次尝试和最后一次成功。
        Map<String, Object> attempt = jdbc.queryForMap("""
                SELECT quality, failure_type, failure_reason, collected_at
                FROM iot_point_history WHERE point_id = ?
                ORDER BY collected_at DESC, id ASC LIMIT 1
                """, point.getId());
        Map<String, Object> good = jdbc.queryForMap("""
                SELECT numeric_value, collected_at FROM iot_point_history
                WHERE point_id = ? AND quality = 'GOOD'
                ORDER BY collected_at DESC, id ASC LIMIT 1
                """, point.getId());
        assertThat(reading.required("lastQuality").asString()).isEqualTo(attempt.get("quality"));
        assertThat(reading.required("failureType").asString()).isEqualTo(attempt.get("failure_type"));
        assertThat(reading.required("failureReason").asString()).isEqualTo(attempt.get("failure_reason"));
        LocalDateTime attemptedAt = LocalDateTime.parse(reading.required("lastAttemptAt").asString(), TIME);
        assertThat(attemptedAt).isEqualTo(attempt.get("collected_at"));
        assertThat(LocalDateTime.parse(reading.required("collectedAt").asString(), TIME)).isEqualTo(good.get("collected_at"));
        assertThat(reading.required("value").asDecimal()).isEqualByComparingTo((BigDecimal) good.get("numeric_value"));
    }

    private static void checkRecord(JsonNode record, Map<String, Object> row) {
        assertThat(record.required("deviceId").asLong()).isEqualTo(row.get("device_id"));
        assertThat(record.required("pointId").asLong()).isEqualTo(row.get("point_id"));
        assertThat(record.required("quality").asString()).isEqualTo(row.get("quality"));
        assertThat(record.required("rawHex").stringValue()).isEqualTo(row.get("raw_value"));
        assertThat(record.required("failureType").stringValue()).isEqualTo(row.get("failure_type"));
        assertThat(record.required("failureReason").stringValue()).isEqualTo(row.get("failure_reason"));
        assertThat(LocalDateTime.parse(record.required("collectedAt").asString(), TIME))
                .isEqualTo(row.get("collected_at"));
        JsonNode value = record.required("value");
        if (row.get("numeric_value") == null) {
            assertThat(value.isNull()).isTrue();
        } else {
            assertThat(value.asDecimal()).isEqualByComparingTo((BigDecimal) row.get("numeric_value"));
        }
    }

    private void checkMinute() {
        LocalDateTime end = FROM.plusSeconds(60);
        Map<String, Object> sql = jdbc.queryForMap("""
                SELECT MIN(numeric_value) AS low_value, MAX(numeric_value) AS high_value,
                       AVG(numeric_value) AS mean_value, COUNT(*) AS valid_count
                FROM iot_point_history
                WHERE point_id = ? AND collected_at >= ? AND collected_at < ?
                  AND quality = 'GOOD' AND numeric_value IS NOT NULL
                """, point.getId(), FROM, end);
        List<PointMinuteStats> result = history.summarizeByMinute(point.getId(), FROM, end);
        assertThat(result).hasSize(1);
        PointMinuteStats minute = result.getFirst();
        assertThat(minute.minuteStart()).isEqualTo(FROM);
        assertThat(minute.minValue()).isEqualByComparingTo("218")
                .isEqualByComparingTo((BigDecimal) sql.get("low_value"));
        assertThat(minute.maxValue()).isEqualByComparingTo("226")
                .isEqualByComparingTo((BigDecimal) sql.get("high_value"));
        assertThat(minute.averageValue()).isEqualByComparingTo("222")
                .isEqualByComparingTo((BigDecimal) sql.get("mean_value"));
        assertThat(minute.validCount()).isEqualTo(5L).isEqualTo(sql.get("valid_count"));
        log.info("第四周验收，分钟最小值 {}，最大值 {}，平均值 {}，有效条数 {}",
                minute.minValue(), minute.maxValue(), minute.averageValue(), minute.validCount());
    }

    private void checkAutomaticCollection(TestMeter meter) throws Exception {
        scheduler.reconcile(List.of(task));
        awaitQuality("GOOD");
        // 至少两次真实 FC03 采集成功，排除前面回放的九条历史。
        await().atMost(8, TimeUnit.SECONDS).until(() -> rowCount() >= 11);
        meter.interruptNextRead();
        JsonNode bad = awaitQuality("BAD");
        assertThat(bad.required("value").asDecimal()).isEqualByComparingTo("220.5");
        assertThat(bad.required("failureType").asString()).isEqualTo("TIMEOUT");
        JsonNode stale = awaitQuality("STALE");
        assertThat(stale.required("lastQuality").asString()).isEqualTo("BAD");
        for (String field : List.of("value", "collectedAt", "lastAttemptAt", "failureType", "failureReason")) {
            assertThat(stale.required(field)).isEqualTo(bad.required(field));
        }
        meter.start();
        JsonNode recovered = awaitQuality("GOOD");
        assertThat(recovered.required("failureType").isNull()).isTrue();
        assertThat(recovered.required("value").asDecimal()).isEqualByComparingTo("220.5");
        LocalDateTime recoveredAt = LocalDateTime.parse(recovered.required("collectedAt").asString(), TIME);
        LocalDateTime failedAt = LocalDateTime.parse(bad.required("lastAttemptAt").asString(), TIME);
        LocalDateTime lastGoodAt = LocalDateTime.parse(bad.required("collectedAt").asString(), TIME);
        assertThat(recoveredAt).isAfter(failedAt);
        assertThat(failedAt).isAfter(lastGoodAt);
        await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
            List<String> qualities = jdbc.queryForList("""
                    SELECT quality FROM iot_point_history
                    WHERE point_id = ? AND collected_at BETWEEN ? AND ? ORDER BY collected_at, id
                    """, String.class, point.getId(), lastGoodAt, recoveredAt);
            assertThat(qualities).containsExactly("GOOD", "BAD", "GOOD");
        });
    }

    private JsonNode awaitQuality(String quality) {
        JsonNode result = await().atMost(8, TimeUnit.SECONDS).until(this::latest,
                (JsonNode reading) -> quality.equals(reading.required("quality").stringValue()));
        log.info("第四周验收，查询时间 {}，展示质量 {}，有效值 {}，采集时间 {}，尝试时间 {}",
                TIME.format(LocalDateTime.now()), quality, result.get("value"), result.get("collectedAt"), result.get("lastAttemptAt"));
        return result;
    }

    private JsonNode latest() {
        JsonNode readings = http.get().uri("/api/devices/{id}/latest", device.getId()).retrieve().body(JsonNode.class);
        assertThat(readings.size()).isEqualTo(1);
        return readings.get(0);
    }

    private JsonNode page(int number) {
        return http.get().uri("/api/points/{id}/history?from={from}&to={to}&page={page}&size={size}",
                point.getId(), TIME.format(FROM), TIME.format(TO), number, PAGE_SIZE)
                .retrieve().body(JsonNode.class);
    }

    private void awaitRows(long count) {
        await().atMost(5, TimeUnit.SECONDS).until(() -> rowCount() == count);
    }

    private long rowCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM iot_point_history WHERE point_id = ?", Long.class, point.getId());
    }

    private PointSample voltage(long offsetMs, int volts) {
        String raw = "%02X %02X".formatted(volts * 10 >> 8, volts * 10 & 0xff);
        return PointSample.good(device.getId(), point.getId(), BigDecimal.valueOf(volts), raw, FROM.plus(offsetMs, ChronoUnit.MILLIS));
    }

    private PointSample timeout(long offsetMs) {
        return PointSample.bad(device.getId(), point.getId(), null, FROM.plus(offsetMs, ChronoUnit.MILLIS),
                PointSample.FailureType.TIMEOUT, "响应超时");
    }

    @AfterEach
    void cleanUp() {
        scheduler.stop();
        workers.shutdown();
        writer.stop();
        if (point != null) {
            jdbc.update("DELETE FROM iot_point_history WHERE device_id = ? AND point_id = ?",
                    device.getId(), point.getId());
            points.deletePoint(point.getId());
        }
        if (task != null) {
            deletion.deleteTask(task.getId());
        }
        if (device != null) {
            deletion.deleteDevice(device.getId());
            if (point != null) {
                String key = RedisKeys.deviceLatest(device.getId());
                String field = point.getId().toString();
                redis.opsForHash().delete(key, field);
                assertThat(redis.opsForHash().hasKey(key, field)).isFalse();
                assertThat(rowCount()).isZero();
                assertThat(points.getById(point.getId())).isNull();
                assertThat(tasks.getById(task.getId())).isNull();
                assertThat(devices.getById(device.getId())).isNull();
                log.info("第四周验收，已核对测试设备 {}、任务 {}、点位 {}、历史和 Redis 字段全部清理",
                        device.getId(), task.getId(), point.getId());
            }
        }
    }
}
