package com.maxqiu.iotlab.server.service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;

import com.maxqiu.iotlab.server.dto.AlarmQueryRequest;
import com.maxqiu.iotlab.server.entity.IotAlarmEvent;
import com.maxqiu.iotlab.server.entity.IotAlarmRule;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.entity.IotPoint;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AlarmService {
    private final IotAlarmEventService events;
    private final IotAlarmRuleService rules;
    private final IotDeviceService devices;
    private final IotPointService points;

    /** 以事件为准分页，只批量补充当前页的配置，删除配置不会隐藏已发生的告警。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AlarmPage query(AlarmQueryRequest request) {
        LambdaQueryWrapper<IotAlarmEvent> query = new LambdaQueryWrapper<>();
        query.eq(request.deviceId() != null, IotAlarmEvent::getDeviceId, request.deviceId());
        query.eq(request.pointId() != null, IotAlarmEvent::getPointId, request.pointId());
        query.eq(request.status() != null, IotAlarmEvent::getStatus, request.status());
        query.isNotNull(Boolean.TRUE.equals(request.acknowledged()), IotAlarmEvent::getAcknowledgedAt);
        query.isNull(Boolean.FALSE.equals(request.acknowledged()), IotAlarmEvent::getAcknowledgedAt);
        long total = events.count(query);
        long offset = (request.page() - 1L) * request.size();
        if (offset >= total) {
            return new AlarmPage(request.page(), request.size(), total, List.of());
        }
        query.orderByDesc(IotAlarmEvent::getTriggeredAt);
        query.orderByDesc(IotAlarmEvent::getId);
        query.last("LIMIT " + request.size() + " OFFSET " + offset);
        List<IotAlarmEvent> rows = events.list(query);
        Map<Long, IotAlarmRule> ruleMap = rules.listByIds(rows.stream().map(IotAlarmEvent::getRuleId).distinct().toList())
                .stream().collect(Collectors.toMap(IotAlarmRule::getId, Function.identity()));
        Map<Long, IotDevice> deviceMap = devices.listByIds(rows.stream().map(IotAlarmEvent::getDeviceId).distinct().toList())
                .stream().collect(Collectors.toMap(IotDevice::getId, Function.identity()));
        Map<Long, IotPoint> pointMap = points.listByIds(rows.stream().map(IotAlarmEvent::getPointId).distinct().toList())
                .stream().collect(Collectors.toMap(IotPoint::getId, Function.identity()));
        List<AlarmInfo> records = rows.stream().map((IotAlarmEvent event) -> new AlarmInfo(event,
                ruleMap.get(event.getRuleId()), deviceMap.get(event.getDeviceId()), pointMap.get(event.getPointId()))).toList();
        return new AlarmPage(request.page(), request.size(), total, records);
    }

    /** 同一人重试保留首次时间。恢复和确认只修改各自的字段，允许事后补确认。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void acknowledge(long id, String name) {
        String actor = name.strip();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
        LambdaUpdateWrapper<IotAlarmEvent> changes = new LambdaUpdateWrapper<>();
        changes.eq(IotAlarmEvent::getId, id);
        changes.isNull(IotAlarmEvent::getAcknowledgedAt);
        changes.le(IotAlarmEvent::getTriggeredAt, now);
        changes.set(IotAlarmEvent::getAcknowledgedBy, actor);
        changes.set(IotAlarmEvent::getAcknowledgedAt, now);
        if (events.update(changes)) {
            return;
        }
        IotAlarmEvent event = events.getById(id);
        if (event == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "告警事件不存在");
        }
        if (event.getAcknowledgedAt() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "触发时间晚于服务器当前时间，请检查时钟");
        }
        if (!actor.equals(event.getAcknowledgedBy())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该告警已由其他人确认，请刷新列表");
        }
    }

    /**
     * @param event 原始告警事件
     * @param rule 当前告警规则，已删除时为空
     * @param device 当前设备配置，已删除时为空
     * @param point 当前点位配置，已删除时为空
     */
    public record AlarmInfo(IotAlarmEvent event, IotAlarmRule rule, IotDevice device, IotPoint point) {
    }

    /**
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @param total 符合条件的事件总数
     * @param records 当前页事件及关联配置
     */
    public record AlarmPage(int page, int size, long total, List<AlarmInfo> records) {
    }
}
