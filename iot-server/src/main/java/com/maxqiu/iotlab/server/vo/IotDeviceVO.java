package com.maxqiu.iotlab.server.vo;

import java.time.LocalDateTime;

import com.fasterxml.jackson.annotation.JsonFormat;

import com.maxqiu.iotlab.server.entity.IotDevice;

/**
 * 设备配置和通信状态。
 *
 * @param id 设备主键
 * @param deviceCode 设备编码
 * @param deviceName 设备名称
 * @param deviceType 设备类别
 * @param host Modbus TCP 主机名或 IP 地址
 * @param port Modbus TCP 端口，范围 1 至 65535
 * @param unitId Modbus 单元标识，范围 0 至 255
 * @param enabled 是否启用，1 是，0 否
 * @param status 通信状态，UNKNOWN、ONLINE、OFFLINE
 * @param lastSeenAt 最近收到有效响应的时间，UTC，精确到毫秒，尚未收到响应时为空
 */
public record IotDeviceVO(
        Long id,
        String deviceCode,
        String deviceName,
        String deviceType,
        String host,
        Integer port,
        Integer unitId,
        Byte enabled,
        String status,
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss.SSS") LocalDateTime lastSeenAt) {
    public static IotDeviceVO from(IotDevice device) {
        return new IotDeviceVO(
                device.getId(),
                device.getDeviceCode(),
                device.getDeviceName(),
                device.getDeviceType(),
                device.getHost(),
                device.getPort(),
                device.getUnitId(),
                device.getEnabled(),
                device.getStatus(),
                device.getLastSeenAt());
    }
}
