package com.maxqiu.iotlab.server.service;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;

import com.maxqiu.iotlab.server.entity.IotAlarmRule;
import com.maxqiu.iotlab.server.mapper.IotAlarmRuleMapper;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class IotAlarmRuleService extends ServiceImpl<IotAlarmRuleMapper, IotAlarmRule> {
    /** 同一监测点可以同时配置上限和下限。 */
    public List<IotAlarmRule> listEnabledByPointId(long pointId) {
        LambdaQueryWrapper<IotAlarmRule> query = new LambdaQueryWrapper<>();
        query.eq(IotAlarmRule::getPointId, pointId);
        query.eq(IotAlarmRule::getEnabled, 1);
        return list(query);
    }

    /** 在告警事务中先锁定规则，避免并发交付同时依据旧状态判定。 */
    List<IotAlarmRule> lockEnabledForPoints(Collection<Long> pointIds) {
        if (pointIds.isEmpty()) {
            return List.of();
        }
        LambdaQueryWrapper<IotAlarmRule> query = new LambdaQueryWrapper<>();
        query.in(IotAlarmRule::getPointId, pointIds);
        query.eq(IotAlarmRule::getEnabled, 1);
        query.orderByAsc(IotAlarmRule::getPointId);
        query.orderByAsc(IotAlarmRule::getId);
        query.last("FOR UPDATE");
        return list(query);
    }

    /** 同一读取块内的点位通常共享采集时间，合并更新已锁定的规则。 */
    void markEvaluated(LocalDateTime collectedAt, List<Long> ruleIds) {
        if (ruleIds.isEmpty()) {
            return;
        }
        LambdaUpdateWrapper<IotAlarmRule> changes = new LambdaUpdateWrapper<>();
        changes.in(IotAlarmRule::getId, ruleIds);
        changes.set(IotAlarmRule::getLastEvaluatedAt, collectedAt);
        int updated = baseMapper.update(null, changes);
        if (updated != ruleIds.size()) {
            throw new IllegalStateException("告警规则判定时间更新不完整");
        }
    }
}
