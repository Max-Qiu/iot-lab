package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.maxqiu.iotlab.server.entity.IotAlarmEvent;
import com.maxqiu.iotlab.server.entity.IotAlarmRule;
import com.maxqiu.iotlab.server.telemetry.EngineeringDecimal;
import com.maxqiu.iotlab.server.telemetry.PointSample;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 在采集锁外按批判定。事件与判定时间同事务提交，服务重启后直接沿用数据库状态。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AlarmEvaluationService {
    private final IotAlarmRuleService rules;
    private final IotAlarmEventService events;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void evaluate(List<PointSample> samples) {
        Map<Long, List<PointSample>> byPoint = new HashMap<>();
        for (PointSample sample : samples) {
            if (sample.quality() == PointSample.Quality.GOOD && sample.value() instanceof BigDecimal) {
                byPoint.computeIfAbsent(sample.pointId(), (Long ignored) -> new ArrayList<>()).add(sample);
            }
        }
        if (byPoint.isEmpty()) {
            return;
        }
        List<IotAlarmRule> enabled = rules.lockEnabledForPoints(byPoint.keySet());
        if (enabled.isEmpty()) {
            return;
        }
        List<Long> ruleIds = enabled.stream().map(IotAlarmRule::getId).toList();
        Map<Long, IotAlarmEvent> active = new HashMap<>();
        for (IotAlarmEvent event : events.listActiveByRuleIds(ruleIds)) {
            active.put(event.getRuleId(), event);
        }
        Map<LocalDateTime, List<Long>> evaluated = new HashMap<>();
        for (IotAlarmRule rule : enabled) {
            LocalDateTime last = evaluateRule(rule, active.get(rule.getId()), byPoint.get(rule.getPointId()));
            if (last != null && !last.equals(rule.getLastEvaluatedAt())) {
                evaluated.computeIfAbsent(last, (LocalDateTime ignored) -> new ArrayList<>()).add(rule.getId());
            }
        }
        evaluated.forEach(rules::markEvaluated);
    }

    private LocalDateTime evaluateRule(IotAlarmRule rule, IotAlarmEvent active, List<PointSample> samples) {
        LocalDateTime last = rule.getLastEvaluatedAt();
        if (active != null && (last == null || last.isBefore(active.getTriggeredAt()))) {
            last = active.getTriggeredAt();
        }
        for (PointSample sample : samples) {
            LocalDateTime at = LocalDateTime.ofInstant(sample.collectedAt(), ZoneOffset.UTC);
            // 与最新值一致，同一毫秒保留先到的有效读数。即使状态未变化，也要防止旧值回放。
            if (last != null && !at.isAfter(last)) {
                continue;
            }
            BigDecimal value = EngineeringDecimal.normalize((BigDecimal) sample.value());
            if (value == null) {
                log.warn("工程值超出告警表精度，跳过规则 {} 的样本 {}", rule.getId(), sample.sampleId());
                continue;
            }
            switch (AlarmTransition.decide(rule, active != null, value)) {
                case TRIGGER -> active = trigger(rule, sample, at, value);
                case RECOVER -> {
                    events.recover(active.getId(), at, value);
                    active = null;
                }
                case KEEP -> {
                    // 滞回区和持续越界都不修改事件。
                }
            }
            last = at;
        }
        return last;
    }

    private IotAlarmEvent trigger(IotAlarmRule rule, PointSample sample, LocalDateTime at, BigDecimal value) {
        IotAlarmEvent event = new IotAlarmEvent();
        event.setRuleId(rule.getId());
        event.setDeviceId(sample.deviceId());
        event.setPointId(sample.pointId());
        event.setSeverity(rule.getSeverity());
        event.setStatus(IotAlarmEvent.Status.ACTIVE);
        event.setTriggeredAt(at);
        event.setTriggerValue(value);
        if (!events.save(event)) {
            throw new IllegalStateException("创建告警事件失败，规则 ID " + rule.getId());
        }
        return event;
    }
}
