package com.maxqiu.iotlab.server;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.maxqiu.iotlab.server.dto.DeviceRequest;
import com.maxqiu.iotlab.server.dto.PointRequest;
import com.maxqiu.iotlab.server.entity.IotAlarmEvent;
import com.maxqiu.iotlab.server.entity.IotAlarmRule;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.entity.IotPoint;
import com.maxqiu.iotlab.server.service.AlarmEvaluationService;
import com.maxqiu.iotlab.server.service.IotAlarmEventService;
import com.maxqiu.iotlab.server.service.IotAlarmRuleService;
import com.maxqiu.iotlab.server.service.IotDeviceService;
import com.maxqiu.iotlab.server.service.IotPointService;
import com.maxqiu.iotlab.server.telemetry.PointSample;

import lombok.RequiredArgsConstructor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 用状态机产生真实事件，核对 MVC 查询、确认和恢复互不覆盖。 */
@SpringBootTest(properties = "iot.collection.enabled=false")
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@RequiredArgsConstructor
@Transactional
class AlarmApiIT {
    private static final String ACK = "/api/alarms/{id}/acknowledge";
    private static final String ACTOR = "{\"acknowledgedBy\":\"  小陈  \"}";
    private static final Instant START = Instant.parse("2025-12-31T23:59:59.123Z");

    private final WebApplicationContext context;
    private final IotAlarmRuleService rules;
    private final IotAlarmEventService events;
    private final AlarmEvaluationService evaluation;
    private final IotDeviceService devices;
    private final IotPointService points;
    private MockMvc mvc;
    private long deviceId;
    private long pointId;
    private long ruleId;
    private long eventId;

    @BeforeEach
    void triggerAlarm() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        IotDevice device = devices.saveDevice(null, new DeviceRequest("W63_" + UUID.randomUUID(), "模拟温控器",
                "THERMOMETER", "127.0.0.1", 1502, 1, (byte) 1));
        deviceId = device.getId();
        IotPoint point = points.createPoint(deviceId, new PointRequest("TEMP", "温度", null, 3, 0, "UINT16",
                "ABCD", new BigDecimal("0.1"), BigDecimal.ZERO, "℃", (byte) 1, (byte) 0));
        pointId = point.getId();
        IotAlarmRule rule = new IotAlarmRule();
        rule.setPointId(pointId);
        rule.setRuleName("温度上限");
        rule.setSeverity("WARNING");
        rule.setOperator(">");
        rule.setThresholdValue(new BigDecimal("80"));
        rule.setRecoveryValue(new BigDecimal("75"));
        rules.save(rule);
        ruleId = rule.getId();
        evaluation.evaluate(List.of(sample(0, "81.5")));
        eventId = events.getActiveByRuleId(ruleId).getId();
    }

    @Test
    void filtersAndPagesWithoutLosingDeletedConfigurations() throws Exception {
        evaluation.evaluate(List.of(sample(1, "75"), sample(2, "85")));
        mvc.perform(get("/api/alarms?deviceId={id}&size=1", deviceId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.records.length()").value(1))
                .andExpect(jsonPath("$.records[0].ruleName").value("温度上限"))
                .andExpect(jsonPath("$.records[0].deviceName").value("模拟温控器"))
                .andExpect(jsonPath("$.records[0].pointName").value("温度"))
                .andExpect(jsonPath("$.records[0].unit").value("℃"))
                .andExpect(jsonPath("$.records[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.records[0].acknowledgedAt").value(nullValue()));
        points.deletePoint(pointId);
        rules.removeById(ruleId);
        mvc.perform(get("/api/alarms?pointId={id}&page=2&size=1", pointId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.records[0].id").value(eventId))
                .andExpect(jsonPath("$.records[0].ruleName").value(nullValue()))
                .andExpect(jsonPath("$.records[0].pointName").value(nullValue()))
                .andExpect(jsonPath("$.records[0].triggeredAt").value("2025-12-31T23:59:59.123Z"))
                .andExpect(jsonPath("$.records[0].triggerValue").value(81.5))
                .andExpect(jsonPath("$.records[0].recoveredAt").value("2026-01-01T00:00:00.123Z"))
                .andExpect(jsonPath("$.records[0].recoveredValue").value(75));
        mvc.perform(get("/api/alarms?pointId={id}&status=RECOVERED&acknowledged=false&page=2", pointId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.records").isEmpty());
    }

    @Test
    void firstActorWinsAndRecoveryKeepsAcknowledgment() throws Exception {
        mvc.perform(post(ACK, eventId).contentType(MediaType.APPLICATION_JSON).content(ACTOR))
                .andExpect(status().isNoContent());
        IotAlarmEvent active = events.getActiveByRuleId(ruleId);
        LocalDateTime time = active.getAcknowledgedAt();
        assertThat(time).isNotNull();
        assertThat(active.getAcknowledgedBy()).isEqualTo("小陈");
        mvc.perform(post(ACK, eventId).contentType(MediaType.APPLICATION_JSON).content(ACTOR))
                .andExpect(status().isNoContent());
        mvc.perform(post(ACK, eventId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"acknowledgedBy\":\"小李\"}")).andExpect(status().isConflict());
        evaluation.evaluate(List.of(sample(1, "75")));
        assertThat(events.getById(eventId).getAcknowledgedAt()).isEqualTo(time);
        mvc.perform(get("/api/alarms?pointId={id}&status=RECOVERED&acknowledged=true", pointId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.page").value(1)).andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.records[0].acknowledgedBy").value("小陈"))
                .andExpect(jsonPath("$.records[0].acknowledgedAt").isString());
    }

    @Test
    void canAcknowledgeAfterRecoveryWithoutReopening() throws Exception {
        evaluation.evaluate(List.of(sample(1, "74")));
        mvc.perform(post(ACK, eventId).contentType(MediaType.APPLICATION_JSON).content(ACTOR))
                .andExpect(status().isNoContent());
        assertThat(events.getActiveByRuleId(ruleId)).isNull();
        assertThat(events.getById(eventId).getAcknowledgedBy()).isEqualTo("小陈");
        mvc.perform(post(ACK, Long.MAX_VALUE).contentType(MediaType.APPLICATION_JSON).content(ACTOR))
                .andExpect(status().isNotFound());
    }

    private PointSample sample(int seconds, String value) {
        return PointSample.good(deviceId, pointId, new BigDecimal(value), null, START.plusSeconds(seconds));
    }
}
