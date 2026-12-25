package com.maxqiu.iotlab.server.dto;

import com.maxqiu.iotlab.server.entity.IotAlarmEvent;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Positive;

/**
 * 告警事件筛选条件，未指定的条件不参与过滤。
 *
 * @param deviceId 触发时所属设备 ID
 * @param pointId 触发时监测点位 ID
 * @param status 告警状态，ACTIVE 活动，RECOVERED 已恢复
 * @param acknowledged 是否已人工确认
 * @param page 页码，从 1 开始，默认 1
 * @param size 每页条数，范围 1 至 100，默认 20
 */
public record AlarmQueryRequest(
        @Positive Long deviceId, @Positive Long pointId, IotAlarmEvent.Status status, Boolean acknowledged,
        @Positive Integer page, @Positive @Max(100) Integer size) {
    public AlarmQueryRequest {
        page = page == null ? 1 : page;
        size = size == null ? 20 : size;
    }
}
