package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;

import com.maxqiu.iotlab.server.entity.IotAlarmRule;

/** 触发使用严格比较，恢复包含边界。滞回区内保留原状态，人工确认不参与判定。 */
enum AlarmTransition {
    KEEP, TRIGGER, RECOVER;

    static AlarmTransition decide(IotAlarmRule rule, boolean active, BigDecimal value) {
        BigDecimal threshold = rule.getThresholdValue();
        BigDecimal recovery = rule.getRecoveryValue();
        boolean upper = switch (rule.getOperator()) {
            case ">" -> true;
            case "<" -> false;
            default -> throw new IllegalArgumentException("不支持的告警比较符 " + rule.getOperator());
        };
        int gap = threshold.compareTo(recovery);
        if (upper ? gap <= 0 : gap >= 0) {
            throw new IllegalArgumentException("告警恢复阈值方向错误，规则 ID " + rule.getId());
        }
        if (active) {
            int comparison = value.compareTo(recovery);
            boolean recovered = upper ? comparison <= 0 : comparison >= 0;
            return recovered ? RECOVER : KEEP;
        }
        int comparison = value.compareTo(threshold);
        boolean exceeded = upper ? comparison > 0 : comparison < 0;
        return exceeded ? TRIGGER : KEEP;
    }
}
