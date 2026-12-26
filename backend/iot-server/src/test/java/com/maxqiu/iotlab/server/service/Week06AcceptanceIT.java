package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.client.RestClient;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;

import com.maxqiu.iotlab.server.entity.IotDeviceCommand;
import com.maxqiu.iotlab.server.entity.IotDeviceCommand.Status;
import com.maxqiu.iotlab.server.entity.IotPoint;
import com.maxqiu.iotlab.server.properties.ControlProperties;
import com.maxqiu.iotlab.server.telemetry.RedisKeys;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

/** 仅在专用演示库和新启动的温控器上显式运行。真实 HTTP、自动采集和写入共用同一服务实例。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"server.address=127.0.0.1",
        "iot.collection.enabled=false", "iot.history.max-wait-ms=100", "iot.control.username=week06-operator",
        "iot.control.writable=false"})
@EnabledIfEnvironmentVariable(named = "SPRING_DATASOURCE_URL", matches = "jdbc:mysql://[^/]+/iot_lab_week06(\\?.*)?")
@EnabledIfEnvironmentVariable(named = "SPRING_DATA_REDIS_DATABASE", matches = "[1-9][0-9]*")
@MockitoSpyBean(types = TemperatureSetpointWriter.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@DirtiesContext
@RequiredArgsConstructor
@Slf4j
class Week06AcceptanceIT {
    private static final String ALARMS = "/api/alarms?deviceId=66001&pointId=660011";
    private static final long SETPOINT = 660012L;
    private static final int CLIENTS = 12;
    private final String runId = UUID.randomUUID().toString();
    private final String token = UUID.randomUUID().toString();
    private final ControlProperties control;
    private final IotPointService points;
    private final IotCollectTaskService tasks;
    private final IotDeviceCommandService commands;
    private final TemperatureSetpointWriter writer;
    private final CollectionScheduler scheduler;
    private final ThreadPoolTaskExecutor workers;
    private final StringRedisTemplate redis;
    private final JdbcTemplate jdbc;
    private RestClient http;

    @Test
    void rejectsBeforeDispatchAndRecoversOneAcknowledgedAlarm(@LocalServerPort int port) throws Exception {
        http = RestClient.builder().baseUrl("http://127.0.0.1:" + port)
                .defaultStatusHandler(HttpStatusCode::isError, (HttpRequest request, ClientHttpResponse response) -> {
                    // 拒绝响应也要核对状态码和业务结果，交给各用例断言。
                }).build();
        String key = RedisKeys.deviceLatest(66001);
        assertThat(jdbc.queryForObject("SELECT DATABASE()", String.class)).isEqualTo("iot_lab_week06");
        assertThat(redis.hasKey(key)).isFalse();
        assertThat(alarms("&status=ACTIVE").required("total").asLong()).isZero();
        long previous = alarms("").required("total").asLong();
        long before = commands.count();
        control.setToken(token);
        try {
            // 先在无任何采集流量的情况下检查拒绝路径，再只调度演示任务。
            checkRejections();
            verifyNoInteractions(writer);
            log.info("第六周验收，拒绝阶段写入入口调用 0 次，批次 {}", runId);
            scheduler.reconcile(List.of(tasks.getById(66001L)));
            awaitTemperature(25.0);
            try {
                concurrentHeating();
                awaitTemperature(85.5);
                checkAlarm(previous);
            } finally {
                // 清理命令独立登记，使用自己的标识，不重新提交升温命令。
                write("reset", "25.0");
                awaitTemperature(25.0);
            }
            checkReceipts(before);
            assertThat(alarms("").required("total").asLong()).isEqualTo(previous + 1);
            assertThat(alarms("&status=ACTIVE").required("total").asLong()).isZero();
        } finally {
            control.setWritable(false);
            scheduler.stop();
            await().atMost(5, TimeUnit.SECONDS).until(() -> workers.getActiveCount() == 0);
            redis.delete(key);
        }
    }

    private void checkRejections() {
        rejected("anonymous", null, 66001, SETPOINT, "85.5", 401);
        rejected("invalid", "invalid", 66001, SETPOINT, "85.5", 401);
        rejected("forbidden", token, 66001, SETPOINT, "85.5", 403);
        control.setWritable(true);
        rejected("device", token, 66002, SETPOINT, "85.5", 422);
        rejected("measurement", token, 66001, 660011, "85.5", 422);
        // 单独关闭白名单点位的可写标志，避免仅由点位 ID 不符导致拒绝。
        changeWritable(1, 0);
        try {
            rejected("readonly", token, 66001, SETPOINT, "85.5", 422);
        } finally {
            changeWritable(0, 1);
        }
        rejected("readonly", token, 66001, SETPOINT, "85.5", 422);
        rejected("low", token, 66001, SETPOINT, "9.9", 422);
        rejected("high", token, 66001, SETPOINT, "90.1", 422);
        rejected("step", token, 66001, SETPOINT, "25.01", 422);
    }

    private void changeWritable(int oldValue, int newValue) {
        LambdaUpdateWrapper<IotPoint> update = new LambdaUpdateWrapper<>();
        update.eq(IotPoint::getId, SETPOINT);
        update.eq(IotPoint::getDeviceId, 66001L);
        update.eq(IotPoint::getPointCode, "SETPOINT");
        update.eq(IotPoint::getWritable, oldValue);
        update.set(IotPoint::getWritable, newValue);
        assertThat(points.update(update)).isTrue();
    }

    private void rejected(String name, String credential, long deviceId, long pointId, String value, int code) {
        ResponseEntity<JsonNode> response = submit(name, credential, deviceId, pointId, value);
        assertThat(response.getStatusCode().value()).isEqualTo(code);
        IotDeviceCommand command = receipt(name, value, Status.REJECTED);
        assertThat(command.getDeviceId()).isEqualTo(deviceId);
        assertThat(command.getPointId()).isEqualTo(pointId);
        assertThat(command.getRequestedBy()).isEqualTo(code == 401 ? null : "week06-operator");
        log.info("第六周验收，{} HTTP {}，{}", name, code, command.getResponse());
    }

    private void concurrentHeating() throws Exception {
        List<Integer> codes = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Integer>> responses = new ArrayList<>();
            for (int index = 0; index < CLIENTS; index++) {
                responses.add(
                        executor.submit(() -> submit("heat", token, 66001, SETPOINT, "85.5").getStatusCode().value()));
            }
            for (Future<Integer> response : responses) {
                codes.add(response.get(10, TimeUnit.SECONDS));
            }
        }
        assertThat(codes).contains(200).containsOnly(200, 202);
        write("heat", "85.50");
        assertThat(submit("heat", token, 66001, SETPOINT, "86").getStatusCode().value()).isEqualTo(409);
        assertThat(submit("heat", null, 66001, SETPOINT, "85.5").getStatusCode().value()).isEqualTo(401);
        verify(writer).writeAndVerify(new BigDecimal("85.5"), 1000);
        verifyNoMoreInteractions(writer);
        log.info("第六周验收，升温并发响应 {}，同值重试 200，改值冲突 409，无凭据重试 401，写入 1 次", codes);
    }

    private void checkAlarm(long previous) {
        await().atMost(5, TimeUnit.SECONDS)
                .untilAsserted(() -> assertThat(alarms("&status=ACTIVE").required("total").asLong()).isOne());
        JsonNode active = singleEvent("&status=ACTIVE&acknowledged=false");
        long eventId = active.required("id").asLong();
        assertThat(active.required("triggerValue").asDouble()).isGreaterThan(80);
        log.info("第六周验收，触发 {}", active);
        String path = "/api/alarms/" + eventId + "/acknowledge";
        for (int attempt = 0; attempt < 2; attempt++) {
            int code = http.post().uri(path).body(Map.of("acknowledgedBy", "验收员")).retrieve().toBodilessEntity()
                    .getStatusCode().value();
            assertThat(code).isEqualTo(204);
        }
        JsonNode confirmed = singleEvent("&status=ACTIVE&acknowledged=true");
        assertThat(confirmed.required("id").asLong()).isEqualTo(eventId);
        // 用历史表证明本次触发后确实连续超限，避免只观察到一个高温样本。
        await().atMost(8, TimeUnit.SECONDS).untilAsserted(() -> assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM iot_point_history h JOIN iot_alarm_event e ON e.point_id = h.point_id
                WHERE e.id = ? AND h.collected_at >= e.triggered_at AND h.quality = 'GOOD' AND h.numeric_value > 80
                """, Long.class, eventId)).isGreaterThanOrEqualTo(3L));
        write("hold", "78.0");
        awaitTemperature(78.0);
        JsonNode holding = singleEvent("&status=ACTIVE&acknowledged=true");
        assertThat(holding).isEqualTo(confirmed);
        assertThat(alarms("").required("total").asLong()).isEqualTo(previous + 1);
        log.info("第六周验收，滞回区内已确认事件 {}", holding);

        write("boundary", "75.0");
        awaitTemperature(75.0);
        await().atMost(5, TimeUnit.SECONDS)
                .untilAsserted(() -> assertThat(alarms("&status=ACTIVE").required("total").asLong()).isZero());
        JsonNode recovered = alarms("").required("records").required(0);
        assertThat(recovered.required("id").asLong()).isEqualTo(eventId);
        assertThat(recovered.required("status").asString()).isEqualTo("RECOVERED");
        assertThat(recovered.required("recoveredValue").asDouble()).isEqualTo(75.0);
        assertThat(recovered.required("recoveredAt").asString())
                .isGreaterThan(active.required("triggeredAt").asString());
        assertThat(recovered.required("acknowledgedAt")).isEqualTo(confirmed.required("acknowledgedAt"));
        assertThat(recovered.required("acknowledgedBy").asString()).isEqualTo("验收员");
        log.info("第六周验收，恢复 {}", recovered);
    }

    private void checkReceipts(long before) throws Exception {
        // 冷却后再重放升温请求，必须返回原回执，不能重新升温。
        write("heat", "85.5");
        assertThat(commands.count()).isEqualTo(before + 13);
        ArgumentCaptor<BigDecimal> targets = ArgumentCaptor.forClass(BigDecimal.class);
        verify(writer, times(4)).writeAndVerify(targets.capture(), eq(1000));
        verifyNoMoreInteractions(writer);
        assertThat(targets.getAllValues()).extracting(BigDecimal::toPlainString).containsExactly("85.5", "78.0", "75.0",
                "25.0");
        log.info("第六周验收，新增审计 13 条，写入入口调用顺序 {}，结束时无活动告警", targets.getAllValues());
    }

    private JsonNode alarms(String filter) {
        return http.get().uri(ALARMS + filter).retrieve().body(JsonNode.class);
    }

    private JsonNode singleEvent(String filter) {
        JsonNode page = alarms(filter);
        assertThat(page.required("total").asLong()).isOne();
        return page.required("records").required(0);
    }

    private void awaitTemperature(double expected) {
        await().atMost(20, TimeUnit.SECONDS).pollInterval(200, TimeUnit.MILLISECONDS).untilAsserted(() -> {
            JsonNode latest = http.get().uri("/api/devices/66001/latest").retrieve().body(JsonNode.class);
            assertThat(latest.size()).isEqualTo(2);
            for (int index = 0; index < 2; index++) {
                JsonNode point = latest.required(index);
                assertThat(point.required("pointId").asLong()).isEqualTo(660011L + index);
                assertThat(point.required("quality").asString("")).isEqualTo("GOOD");
                assertThat(point.required("value").asDouble()).isEqualTo(expected);
            }
            log.info("第六周验收，实测与设定值均为 {} ℃，采集时间 {}", expected, latest.required(0).required("collectedAt"));
        });
    }

    private void write(String name, String value) {
        ResponseEntity<JsonNode> response = submit(name, token, 66001, SETPOINT, value);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody().required("status").asString()).isEqualTo("SUCCESS");
        IotDeviceCommand command = receipt(name, value, Status.SUCCESS);
        assertThat(command.getRequestedBy()).isEqualTo("week06-operator");
        assertThat(command.getResponse()).contains("FC06", "FC03");
    }

    private IotDeviceCommand receipt(String name, String value, Status status) {
        IotDeviceCommand command = commands.getByRequestId(runId + "-" + name);
        assertThat(command.getStatus()).isEqualTo(status);
        assertThat(command.getTargetValue()).isEqualByComparingTo(value);
        assertThat(command.getCompletedAt()).isAfterOrEqualTo(command.getRequestedAt());
        assertThat(command.getResponse()).isNotBlank();
        return command;
    }

    private ResponseEntity<JsonNode> submit(String name, String credential, long deviceId, long pointId, String value) {
        RestClient.RequestBodySpec request = http.post().uri("/api/devices/{id}/commands", deviceId);
        if (credential != null) {
            request.header("Authorization", "Bearer " + credential);
        }
        return request
                .body(Map.of("requestId", runId + "-" + name, "pointId", pointId, "targetValue", new BigDecimal(value)))
                .retrieve().toEntity(JsonNode.class);
    }
}
