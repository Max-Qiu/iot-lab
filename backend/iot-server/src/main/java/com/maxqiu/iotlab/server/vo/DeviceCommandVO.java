package com.maxqiu.iotlab.server.vo;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.fasterxml.jackson.annotation.JsonFormat;

import com.maxqiu.iotlab.server.entity.IotDeviceCommand;

/**
 * @param requestId 全局幂等请求标识，区分大小写，最长 64 个字符
 * @param deviceId 请求的设备 ID
 * @param pointId 请求的点位 ID
 * @param targetValue 请求写入的工程值
 * @param requestedBy 服务端认证的发起人
 * @param requestedAt 收到请求的时间，UTC，精确到毫秒
 * @param status 处理状态，UNKNOWN 表示无法判断设备是否执行
 * @param response 设备响应或处理结果说明，待处理时可为空
 * @param completedAt 本次处理完成时间，UTC，精确到毫秒，待处理时为空
 */
public record DeviceCommandVO(String requestId, long deviceId, long pointId, BigDecimal targetValue, String requestedBy,
                              @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'") LocalDateTime requestedAt,
                              IotDeviceCommand.Status status, String response,
                              @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'") LocalDateTime completedAt) {
    public static DeviceCommandVO from(IotDeviceCommand command) {
        return new DeviceCommandVO(command.getRequestId(), command.getDeviceId(), command.getPointId(),
                command.getTargetValue().stripTrailingZeros(),
                command.getRequestedBy(), command.getRequestedAt(), command.getStatus(), command.getResponse(),
                command.getCompletedAt());
    }
}
