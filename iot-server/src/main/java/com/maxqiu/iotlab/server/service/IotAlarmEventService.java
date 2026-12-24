package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;

import com.maxqiu.iotlab.server.entity.IotAlarmEvent;
import com.maxqiu.iotlab.server.mapper.IotAlarmEventMapper;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class IotAlarmEventService extends ServiceImpl<IotAlarmEventMapper, IotAlarmEvent> {
    /** 服务重启后也能定位尚未恢复的事件，包括已人工确认的事件。 */
    public IotAlarmEvent getActiveByRuleId(long ruleId) {
        LambdaQueryWrapper<IotAlarmEvent> query = new LambdaQueryWrapper<>();
        query.eq(IotAlarmEvent::getActiveRuleId, ruleId);
        return getOne(query);
    }

    List<IotAlarmEvent> listActiveByRuleIds(List<Long> ruleIds) {
        if (ruleIds.isEmpty()) {
            return List.of();
        }
        LambdaQueryWrapper<IotAlarmEvent> query = new LambdaQueryWrapper<>();
        query.in(IotAlarmEvent::getActiveRuleId, ruleIds);
        return list(query);
    }

    /** 仅结束本次判定看到的活动事件，保留并发写入的人工确认信息。 */
    void recover(long eventId, LocalDateTime collectedAt, BigDecimal value) {
        LambdaUpdateWrapper<IotAlarmEvent> changes = new LambdaUpdateWrapper<>();
        changes.eq(IotAlarmEvent::getId, eventId);
        changes.eq(IotAlarmEvent::getStatus, IotAlarmEvent.Status.ACTIVE);
        changes.le(IotAlarmEvent::getTriggeredAt, collectedAt);
        changes.set(IotAlarmEvent::getStatus, IotAlarmEvent.Status.RECOVERED);
        changes.set(IotAlarmEvent::getRecoveredAt, collectedAt);
        changes.set(IotAlarmEvent::getRecoveredValue, value);
        if (!update(changes)) {
            throw new IllegalStateException("告警事件已变化，无法恢复，事件 ID " + eventId);
        }
    }
}
