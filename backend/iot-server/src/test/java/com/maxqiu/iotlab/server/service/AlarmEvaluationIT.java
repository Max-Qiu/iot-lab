package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestConstructor;
import org.springframework.transaction.annotation.Transactional;

import org.junit.jupiter.api.Test;

import com.maxqiu.iotlab.server.entity.IotAlarmEvent;
import com.maxqiu.iotlab.server.entity.IotAlarmRule;
import com.maxqiu.iotlab.server.telemetry.PointSample;

import lombok.RequiredArgsConstructor;

import static org.assertj.core.api.Assertions.assertThat;

/** 同一事务内检查事件和判定时间，结束时回滚。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "iot.collection.enabled=false")
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@RequiredArgsConstructor
@Transactional
class AlarmEvaluationIT {
    private static final Instant START = Instant.parse("2026-12-23T23:59:59.987Z");
    private final long pointId = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
    private final AlarmEvaluationService alarms;
    private final IotAlarmRuleService rules;
    private final IotAlarmEventService events;
    private final JdbcTemplate jdbc;

    @Test
    void suppressesRepeatedHighsAndPreservesAcknowledgmentThroughRecovery() {
        long id = rule(">", "80", "75", true);
        List<PointSample> samples = new ArrayList<>();
        samples.add(value(0, "80"));
        for (int index = 1; index <= 100; index++) {
            samples.add(value(index, "81.125"));
        }
        alarms.evaluate(samples);
        IotAlarmEvent first = events.getActiveByRuleId(id);
        assertThat(first.getDeviceId()).isEqualTo(6L);
        assertThat(first.getPointId()).isEqualTo(pointId);
        assertThat(first.getSeverity()).isEqualTo("WARNING");
        assertThat(first.getTriggeredAt()).isEqualTo(time(1));
        assertThat(first.getTriggerValue()).isEqualByComparingTo("81.125");

        IotAlarmEvent ack = new IotAlarmEvent();
        ack.setId(first.getId());
        ack.setAcknowledgedAt(time(101));
        ack.setAcknowledgedBy("值班员");
        assertThat(events.updateById(ack)).isTrue();
        alarms.evaluate(List.of(value(102, "78"), value(103, "85")));
        assertThat(events.getActiveByRuleId(id).getId()).isEqualTo(first.getId());
        assertThat(count(id)).isOne();

        alarms.evaluate(List.of(value(104, "75.00")));
        assertThat(events.getActiveByRuleId(id)).isNull();
        IotAlarmEvent recovered = events.getById(first.getId());
        assertThat(recovered.getStatus()).isEqualTo(IotAlarmEvent.Status.RECOVERED);
        assertThat(recovered.getRecoveredValue()).isEqualByComparingTo("75");
        assertThat(recovered.getRecoveredAt()).isEqualTo(time(104));
        assertThat(recovered.getAcknowledgedAt()).isEqualTo(time(101));
        assertThat(recovered.getAcknowledgedBy()).isEqualTo("值班员");

        alarms.evaluate(samples);
        assertThat(count(id)).isOne();
        alarms.evaluate(List.of(value(105, "81")));
        assertThat(events.getActiveByRuleId(id).getId()).isNotEqualTo(first.getId());
        assertThat(count(id)).isEqualTo(2);
    }

    @Test
    void tracksIndependentRulesAndAllTransitionsWithinOneDelivery() {
        long high = rule(">", "80", "75", true);
        long low = rule("<", "10", "15", true);
        long disabled = rule(">", "60", "50", false);
        alarms.evaluate(List.of(value(0, "9"), value(1, "12"), value(2, "15"),
                value(3, "83"), value(4, "9"), value(5, "10")));

        assertThat(count(disabled)).isZero();
        assertThat(rules.getById(disabled).getLastEvaluatedAt()).isNull();
        assertThat(count(high)).isOne();
        assertThat(events.getActiveByRuleId(high)).isNull();
        assertThat(count(low)).isEqualTo(2);
        assertThat(events.getActiveByRuleId(low).getTriggeredAt()).isEqualTo(time(4));
        assertThat(rules.getById(high).getLastEvaluatedAt()).isEqualTo(time(5));
        assertThat(rules.getById(low).getLastEvaluatedAt()).isEqualTo(time(5));
    }

    @Test
    void ignoresOldDuplicateAndUnusableSamplesEvenWithoutATransition() {
        long id = rule(">", "80", "75", true);
        alarms.evaluate(List.of(value(10, "70"), value(9, "81"), value(10, "82")));
        assertThat(count(id)).isZero();
        alarms.evaluate(List.of(value(11, "81"), value(13, "79")));
        alarms.evaluate(List.of(value(12, "70"), value(13, "74"),
                PointSample.bad(6, pointId, null, START.plusMillis(14), PointSample.FailureType.TIMEOUT, "超时"),
                PointSample.good(6, pointId, false, "00", START.plusMillis(15)),
                value(16, "1.4E-45"), value(17, "-3.4E+38")));
        assertThat(events.getActiveByRuleId(id).getTriggeredAt()).isEqualTo(time(11));
        assertThat(rules.getById(id).getLastEvaluatedAt()).isEqualTo(time(13));
    }

    private long rule(String operator, String threshold, String recovery, boolean enabled) {
        IotAlarmRule rule = new IotAlarmRule();
        rule.setPointId(pointId);
        rule.setRuleName("温度监测");
        rule.setOperator(operator);
        rule.setThresholdValue(new BigDecimal(threshold));
        rule.setRecoveryValue(new BigDecimal(recovery));
        rule.setSeverity("WARNING");
        rule.setEnabled(enabled ? (byte) 1 : (byte) 0);
        rules.save(rule);
        return rule.getId();
    }

    private int count(long ruleId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM iot_alarm_event WHERE rule_id = ?", Integer.class, ruleId);
    }

    private PointSample value(int offsetMs, String number) {
        return PointSample.good(6, pointId, new BigDecimal(number), null, START.plusMillis(offsetMs));
    }

    private LocalDateTime time(int offsetMs) {
        return LocalDateTime.ofInstant(START.plusMillis(offsetMs), ZoneOffset.UTC);
    }
}
