package com.maxqiu.iotlab.server.vo;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.fasterxml.jackson.annotation.JsonFormat;

import com.maxqiu.iotlab.server.entity.IotAlarmEvent;
import com.maxqiu.iotlab.server.service.AlarmService.AlarmInfo;

/**
 * @param id 告警事件主键
 * @param ruleId 触发规则 ID
 * @param ruleName 当前告警规则名称，已删除时为空
 * @param deviceId 触发时所属设备 ID
 * @param deviceName 当前设备名称，已删除时为空
 * @param pointId 触发时监测点位 ID
 * @param pointName 当前点位名称，已删除时为空
 * @param unit 当前点位工程单位，未配置或已删除时为空
 * @param severity 触发时的告警级别
 * @param status 告警状态，人工确认不改变活动或恢复状态
 * @param triggeredAt 触发样本采集时间，UTC，精确到毫秒
 * @param triggerValue 触发样本工程值
 * @param recoveredAt 恢复样本采集时间，UTC，精确到毫秒，活动时为空
 * @param recoveredValue 恢复样本工程值，活动时为空
 * @param acknowledgedAt 人工确认时间，UTC，精确到毫秒，未确认时为空
 * @param acknowledgedBy 确认人，未确认时为空
 */
public record AlarmVO(long id, long ruleId, String ruleName, long deviceId, String deviceName, long pointId,
                      String pointName, String unit, String severity, IotAlarmEvent.Status status,
                      @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'") LocalDateTime triggeredAt,
                      BigDecimal triggerValue,
                      @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'") LocalDateTime recoveredAt,
                      BigDecimal recoveredValue,
                      @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'") LocalDateTime acknowledgedAt,
                      String acknowledgedBy) {
    public static AlarmVO from(AlarmInfo info) {
        IotAlarmEvent event = info.event();
        return new AlarmVO(event.getId(), event.getRuleId(), info.rule() == null ? null : info.rule().getRuleName(),
                event.getDeviceId(), info.device() == null ? null : info.device().getDeviceName(), event.getPointId(),
                info.point() == null ? null : info.point().getPointName(), info.point() == null ? null : info.point().getUnit(),
                event.getSeverity(), event.getStatus(), event.getTriggeredAt(), event.getTriggerValue(),
                event.getRecoveredAt(), event.getRecoveredValue(), event.getAcknowledgedAt(), event.getAcknowledgedBy());
    }
}
