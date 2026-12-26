package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.context.TestConstructor;
import org.springframework.transaction.annotation.Transactional;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

import com.maxqiu.iotlab.server.entity.IotAlarmEvent;
import com.maxqiu.iotlab.server.entity.IotAlarmRule;
import com.maxqiu.iotlab.server.entity.IotDeviceCommand;

import lombok.RequiredArgsConstructor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 在已执行 schema.sql 的 MySQL 库验证映射和约束。各测试独立回滚，不启动采集。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "iot.collection.enabled=false")
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@RequiredArgsConstructor
@Transactional
class AlarmCommandModelIT {
    private static final LocalDateTime START = LocalDateTime.parse("2026-12-24T00:00:00.123");

    private final IotAlarmRuleService rules;
    private final IotAlarmEventService events;
    private final IotDeviceCommandService commands;
    private final long pointId = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);

    @Test
    void loadsOnlyEnabledRulesForThePoint() {
        IotAlarmRule high = rule(">", "75.25");
        IotAlarmRule low = rule("<", "85");
        IotAlarmRule disabled = rule(">", "70");
        disabled.setEnabled((byte) 0);
        IotAlarmRule other = rule("<", "90");
        other.setPointId(pointId - 1);
        rules.save(high);
        rules.save(low);
        rules.save(disabled);
        rules.save(other);

        List<IotAlarmRule> enabled = rules.listEnabledByPointId(pointId);
        assertThat(enabled).extracting(IotAlarmRule::getId).containsExactlyInAnyOrder(high.getId(), low.getId());
        IotAlarmRule stored = rules.getById(high.getId());
        assertThat(stored.getOperator()).isEqualTo(">");
        assertThat(stored.getRecoveryValue()).isEqualByComparingTo("75.25");
        assertThat(stored.getCreateTime()).isNotNull();
        assertThat(stored.getUpdateTime()).isNotNull();
    }

    @Test
    void rejectsUnsupportedOperatorsAndInvalidHysteresis() {
        assertCheckViolation(() -> rules.save(rule("=", "70")));
        assertCheckViolation(() -> rules.save(rule(">", "80")));
        assertCheckViolation(() -> rules.save(rule("<", "79")));
    }

    @Test
    void acknowledgmentKeepsTheActiveSlotUntilRecovery() {
        IotAlarmRule rule = rule(">", "75");
        rules.save(rule);
        IotAlarmEvent first = event(rule, START);
        events.save(first);
        IotAlarmEvent acknowledgment = new IotAlarmEvent();
        acknowledgment.setId(first.getId());
        acknowledgment.setAcknowledgedAt(START.plusSeconds(1));
        acknowledgment.setAcknowledgedBy("值班员");
        assertThat(events.updateById(acknowledgment)).isTrue();

        IotAlarmEvent active = events.getActiveByRuleId(rule.getId());
        assertThat(active.getStatus()).isEqualTo(IotAlarmEvent.Status.ACTIVE);
        assertThat(active.getTriggeredAt()).isEqualTo(START);
        assertThat(active.getAcknowledgedBy()).isEqualTo("值班员");
        assertThatThrownBy(() -> events.save(event(rule, START.plusSeconds(2))))
                .isInstanceOf(DuplicateKeyException.class);

        recover(first.getId(), START.plusSeconds(3));
        assertThat(events.getActiveByRuleId(rule.getId())).isNull();
        IotAlarmEvent second = event(rule, START.plusSeconds(4));
        events.save(second);
        recover(second.getId(), START.plusSeconds(5));

        IotAlarmEvent recovered = events.getById(first.getId());
        assertThat(recovered.getActiveRuleId()).isNull();
        assertThat(recovered.getStatus()).isEqualTo(IotAlarmEvent.Status.RECOVERED);
        assertThat(recovered.getAcknowledgedAt()).isEqualTo(START.plusSeconds(1));
        assertThat(recovered.getRecoveredAt()).isEqualTo(START.plusSeconds(3));
        assertThat(events.getById(second.getId()).getAcknowledgedAt()).isNull();
    }

    @Test
    void rejectsIncompleteRecoveryAndAcknowledgment() {
        IotAlarmRule rule = rule(">", "75");
        rules.save(rule);
        IotAlarmEvent missingValue = event(rule, START);
        missingValue.setStatus(IotAlarmEvent.Status.RECOVERED);
        missingValue.setRecoveredAt(START.plusSeconds(1));
        assertCheckViolation(() -> events.save(missingValue));
        IotAlarmEvent missingActor = event(rule, START);
        missingActor.setAcknowledgedAt(START.plusSeconds(1));
        assertCheckViolation(() -> events.save(missingActor));
    }

    @Test
    void retainsOriginalCommandAcrossDuplicateRequestsAndUnknownOutcome() {
        String requestId = UUID.randomUUID().toString();
        IotDeviceCommand first = command(requestId);
        commands.save(first);
        assertThat(commands.getByRequestId(requestId).getStatus()).isEqualTo(IotDeviceCommand.Status.PENDING);
        IotDeviceCommand duplicate = command(requestId);
        duplicate.setTargetValue(BigDecimal.TEN);
        assertThatThrownBy(() -> commands.save(duplicate)).isInstanceOf(DuplicateKeyException.class);

        IotDeviceCommand outcome = new IotDeviceCommand();
        outcome.setId(first.getId());
        outcome.setStatus(IotDeviceCommand.Status.UNKNOWN);
        outcome.setResponse("响应超时");
        outcome.setCompletedAt(START.plusNanos(500_000_000));
        assertThat(commands.updateById(outcome)).isTrue();
        IotDeviceCommand stored = commands.getByRequestId(requestId);
        assertThat(stored.getStatus()).isEqualTo(IotDeviceCommand.Status.UNKNOWN);
        assertThat(stored.getTargetValue()).isEqualByComparingTo("25.5");
        assertThat(stored.getRequestedBy()).isEqualTo("操作员");
        assertThat(stored.getRequestedAt()).isEqualTo(START);
        assertThat(stored.getCompletedAt()).isEqualTo(outcome.getCompletedAt());
        assertThat(stored.getResponse()).isEqualTo("响应超时");
    }

    @Test
    void requiresAnActorForExecutionAndAResultForCompletedCommands() {
        IotDeviceCommand anonymous = command(UUID.randomUUID().toString());
        anonymous.setRequestedBy(null);
        assertCheckViolation(() -> commands.save(anonymous));
        anonymous.setStatus(IotDeviceCommand.Status.REJECTED);
        anonymous.setResponse("未认证");
        anonymous.setCompletedAt(START);
        assertThat(commands.save(anonymous)).isTrue();

        IotDeviceCommand incomplete = command(UUID.randomUUID().toString());
        incomplete.setStatus(IotDeviceCommand.Status.SUCCESS);
        assertCheckViolation(() -> commands.save(incomplete));
    }

    private static void assertCheckViolation(ThrowingCallable insert) {
        // CREATE TABLE LIKE 会重新命名 CHECK。每条用例仅违反一个条件，按 MySQL 错误码识别约束拒绝。
        assertThatThrownBy(insert).rootCause().isInstanceOfSatisfying(SQLException.class,
                (SQLException failure) -> assertThat(failure.getErrorCode()).isEqualTo(3819));
    }

    private IotAlarmRule rule(String operator, String recoveryValue) {
        IotAlarmRule rule = new IotAlarmRule();
        rule.setPointId(pointId);
        rule.setRuleName("温度监测");
        rule.setOperator(operator);
        rule.setThresholdValue(new BigDecimal("80"));
        rule.setRecoveryValue(new BigDecimal(recoveryValue));
        rule.setSeverity("WARNING");
        return rule;
    }

    private IotAlarmEvent event(IotAlarmRule rule, LocalDateTime triggeredAt) {
        IotAlarmEvent event = new IotAlarmEvent();
        event.setRuleId(rule.getId());
        event.setDeviceId(1L);
        event.setPointId(rule.getPointId());
        event.setSeverity(rule.getSeverity());
        event.setTriggeredAt(triggeredAt);
        event.setTriggerValue(new BigDecimal("81.5"));
        return event;
    }

    private void recover(long eventId, LocalDateTime recoveredAt) {
        IotAlarmEvent recovery = new IotAlarmEvent();
        recovery.setId(eventId);
        recovery.setStatus(IotAlarmEvent.Status.RECOVERED);
        recovery.setRecoveredAt(recoveredAt);
        recovery.setRecoveredValue(new BigDecimal("75"));
        assertThat(events.updateById(recovery)).isTrue();
    }

    private IotDeviceCommand command(String requestId) {
        IotDeviceCommand command = new IotDeviceCommand();
        command.setRequestId(requestId);
        command.setDeviceId(1L);
        command.setPointId(pointId);
        command.setTargetValue(new BigDecimal("25.5"));
        command.setRequestedBy("操作员");
        command.setRequestedAt(START);
        return command;
    }
}
