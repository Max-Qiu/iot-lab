package com.maxqiu.iotlab.server;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.maxqiu.iotlab.server.dto.CollectTaskRequest;
import com.maxqiu.iotlab.server.dto.DeviceRequest;
import com.maxqiu.iotlab.server.dto.PointRequest;
import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.entity.IotPoint;
import com.maxqiu.iotlab.server.service.IotCollectTaskService;
import com.maxqiu.iotlab.server.service.IotDeviceService;
import com.maxqiu.iotlab.server.service.IotPointService;
import com.maxqiu.iotlab.server.telemetry.PointHistoryStore;
import com.maxqiu.iotlab.server.telemetry.PointSample;
import com.maxqiu.iotlab.server.telemetry.RedisKeys;
import com.maxqiu.iotlab.server.telemetry.RedisLatestValueStore;

import lombok.RequiredArgsConstructor;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 关闭调度，用真实 MySQL、Redis 与 Spring MVC 核对只读接口。 */
@SpringBootTest(properties = "iot.collection.enabled=false")
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@RequiredArgsConstructor
@Transactional
class TelemetryApiIT {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private static final String LATEST = "/api/devices/{id}/latest";
    private static final String HISTORY = "/api/points/{id}/history";
    private static final String FROM = "2026-12-22 23:59:59.123";
    private static final String TO = "2026-12-23 00:00:01.000";

    private final WebApplicationContext context;
    private final IotDeviceService devices;
    private final IotCollectTaskService tasks;
    private final IotPointService points;
    private final PointHistoryStore history;
    private final RedisLatestValueStore latest;
    private final StringRedisTemplate redis;
    private MockMvc mvc;
    private long deviceId;
    private long pointId;
    private long taskId;

    @BeforeEach
    void createPoint() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        DeviceRequest request = new DeviceRequest("W4_" + UUID.randomUUID(), "接口测试电表",
                "METER", "127.0.0.1", 1502, 1, (byte) 1);
        IotDevice device = devices.saveDevice(null, request);
        deviceId = device.getId();
        IotCollectTask task = tasks.createTask(new CollectTaskRequest(deviceId, "接口测试任务", 10000, 500, 0, (byte) 1));
        taskId = task.getId();
        IotPoint voltage = points.createPoint(deviceId, new PointRequest("VOLTAGE", "电压", taskId, 3, 0, "UINT16",
                "ABCD", new BigDecimal("0.1"), BigDecimal.ZERO, "V", (byte) 1, (byte) 0));
        pointId = voltage.getId();
    }

    @Test
    void latestDistinguishesMissingStaleFailedAndRecoveredValues() throws Exception {
        IotPoint flag = points.createPoint(deviceId, new PointRequest("FLAG", "开关", taskId, 1, 0, "BOOL",
                null, null, null, null, (byte) 1, (byte) 0));
        LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(1).plus(123, ChronoUnit.MILLIS);
        LocalDateTime previous = now.minusSeconds(60);
        try {
            mvc.perform(get(LATEST, deviceId)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(2))
                    .andExpect(jsonPath("$[0].pointId").value(pointId))
                    .andExpect(jsonPath("$[0].quality").value(nullValue()))
                    .andExpect(jsonPath("$[0].value").value(nullValue()));
            latest.update(List.of(timeout(previous.minusSeconds(1))));
            mvc.perform(get(LATEST, deviceId)).andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].lastQuality").value("BAD"))
                    .andExpect(jsonPath("$[0].collectedAt").value(nullValue()))
                    .andExpect(jsonPath("$[0].value").value(nullValue()));
            latest.update(List.of(voltage(previous), timeout(now),
                    PointSample.good(deviceId, flag.getId(), false, "00", now)));
            mvc.perform(get(LATEST, deviceId)).andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].pointCode").value("VOLTAGE"))
                    .andExpect(jsonPath("$[0].unit").value("V"))
                    .andExpect(jsonPath("$[0].value").value(220.5))
                    .andExpect(jsonPath("$[0].collectedAt").value(TIME.format(previous)))
                    .andExpect(jsonPath("$[0].quality").value("STALE"))
                    .andExpect(jsonPath("$[0].lastAttemptAt").value(TIME.format(now)))
                    .andExpect(jsonPath("$[0].lastQuality").value("BAD"))
                    .andExpect(jsonPath("$[0].failureType").value("TIMEOUT"))
                    .andExpect(jsonPath("$[1].quality").value("GOOD"))
                    .andExpect(jsonPath("$[1].value").value(false));

            latest.update(List.of(voltage(now.minusSeconds(2))));
            mvc.perform(get(LATEST, deviceId)).andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].quality").value("BAD"))
                    .andExpect(jsonPath("$[0].failureReason").value("响应超时"));
            latest.update(List.of(voltage(now.plus(1, ChronoUnit.MILLIS))));
            mvc.perform(get(LATEST, deviceId)).andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].quality").value("GOOD"))
                    .andExpect(jsonPath("$[0].failureType").value(nullValue()));
        } finally {
            redis.opsForHash().delete(RedisKeys.deviceLatest(deviceId), Long.toString(pointId), flag.getId().toString());
        }
    }

    @Test
    void returnsStablePagesWithinBeijingRangeIncludingFailures() throws Exception {
        LocalDateTime start = LocalDateTime.parse(FROM, TIME);
        LocalDateTime midnight = LocalDateTime.parse("2026-12-23T00:00:00");
        PointSample good = voltage(midnight);
        PointSample failed = timeout(midnight);
        history.writeBatch(List.of(good, failed, voltage(LocalDateTime.parse(TO, TIME)), voltage(start.minus(1, ChronoUnit.MILLIS))));
        history.writeBatch(List.of(voltage(start), good));
        mvc.perform(get(HISTORY, pointId).param("from", FROM).param("to", TO)).andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1)).andExpect(jsonPath("$.size").value(100))
                .andExpect(jsonPath("$.total").value(3)).andExpect(jsonPath("$.records.length()").value(3))
                .andExpect(jsonPath("$.durationMs").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.records[0].elapsedMs").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.records[0].sampleId").value(failed.sampleId().toString()))
                .andExpect(jsonPath("$.records[0].quality").value("BAD"))
                .andExpect(jsonPath("$.records[0].value").value(nullValue()))
                .andExpect(jsonPath("$.records[0].failureType").value("TIMEOUT"))
                .andExpect(jsonPath("$.records[0].collectedAt").value("2026-12-23 00:00:00.000"))
                .andExpect(jsonPath("$.records[2].collectedAt").value(FROM));
        mvc.perform(get(HISTORY, pointId).param("from", FROM).param("to", TO)
                        .param("page", "2").param("size", "1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3)).andExpect(jsonPath("$.records.length()").value(1))
                .andExpect(jsonPath("$.records[0].sampleId").value(good.sampleId().toString()))
                .andExpect(jsonPath("$.records[0].rawHex").value("08 9D"))
                .andExpect(jsonPath("$.records[0].value").value(220.5));
        mvc.perform(get(HISTORY, pointId).param("from", FROM).param("to", TO)
                        .param("page", "2147483647").param("size", "1000")).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3)).andExpect(jsonPath("$.records").isEmpty());
    }

    @Test
    void keepsBooleanHistoryTyped() throws Exception {
        IotPoint flag = points.createPoint(deviceId, new PointRequest("FLAG", "开关", taskId, 1, 0, "BOOL",
                null, null, null, null, (byte) 1, (byte) 0));
        history.writeBatch(List.of(PointSample.good(deviceId, flag.getId(), false, "00", LocalDateTime.parse(FROM, TIME))));
        mvc.perform(get(HISTORY, flag.getId()).param("from", FROM).param("to", TO))
                .andExpect(status().isOk()).andExpect(jsonPath("$.records[0].value").value(false));
    }

    @Test
    void rejectsInvalidRangesAndMissingResources() throws Exception {
        for (String from : List.of(TO, "2026-12-23 00:00:02.000", "2026-12-22 23:59:59.1234",
                "2026-12-22T23:59:59.123Z", "2026-12-23T07:59:59.123+08:00")) {
            mvc.perform(get(HISTORY, pointId).param("from", from).param("to", TO))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value(400));
        }
        mvc.perform(get(LATEST, Long.MAX_VALUE)).andExpect(status().isNotFound());
        mvc.perform(get(HISTORY, Long.MAX_VALUE).param("from", FROM).param("to", TO)).andExpect(status().isNotFound());
        mvc.perform(get(HISTORY, pointId).param("from", FROM).param("to", TO)).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0)).andExpect(jsonPath("$.records").isEmpty());
    }

    private PointSample voltage(LocalDateTime at) {
        return PointSample.good(deviceId, pointId, new BigDecimal("220.5"), "08 9D", at);
    }

    private PointSample timeout(LocalDateTime at) {
        return PointSample.bad(deviceId, pointId, null, at, PointSample.FailureType.TIMEOUT, "响应超时");
    }
}
