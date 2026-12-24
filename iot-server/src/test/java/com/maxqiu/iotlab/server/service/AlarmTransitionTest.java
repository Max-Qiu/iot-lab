package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.maxqiu.iotlab.server.entity.IotAlarmRule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class AlarmTransitionTest {
    @ParameterizedTest
    @CsvSource({
            ">, 80, 75, false, 80.00, KEEP",
            ">, 80, 75, false, 80.01, TRIGGER",
            ">, 80, 75, false, 78, KEEP",
            ">, 80, 75, true, 85, KEEP",
            ">, 80, 75, true, 75.01, KEEP",
            ">, 80, 75, true, 75.0, RECOVER",
            ">, 80, 75, true, 74, RECOVER",
            "<, -5, -2, false, -5.00, KEEP",
            "<, -5, -2, false, -5.01, TRIGGER",
            "<, -5, -2, false, -4, KEEP",
            "<, -5, -2, true, -8, KEEP",
            "<, -5, -2, true, -2.01, KEEP",
            "<, -5, -2, true, -2.0, RECOVER",
            "<, -5, -2, true, 0, RECOVER"
    })
    void comparesEngineeringValues(String operator, BigDecimal threshold, BigDecimal recovery,
                                   boolean active, BigDecimal value, AlarmTransition expected) {
        IotAlarmRule rule = new IotAlarmRule();
        rule.setOperator(operator);
        rule.setThresholdValue(threshold);
        rule.setRecoveryValue(recovery);
        assertThat(AlarmTransition.decide(rule, active, value)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({"=, 75", ">, 80", ">, 81", "<, 79"})
    void rejectsInvalidRules(String operator, BigDecimal recovery) {
        IotAlarmRule rule = new IotAlarmRule();
        rule.setOperator(operator);
        rule.setThresholdValue(new BigDecimal("80"));
        rule.setRecoveryValue(recovery);
        assertThatIllegalArgumentException().isThrownBy(() -> AlarmTransition.decide(rule, false, BigDecimal.ONE));
    }
}
