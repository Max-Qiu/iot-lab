package com.maxqiu.iotlab.server.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 设备的可编辑字段。主键、通信状态和最近响应时间由服务端维护。
 *
 * @param deviceCode 设备编码，全局唯一，最长 64 个字符
 * @param deviceName 设备名称，最长 100 个字符
 * @param deviceType 设备类别，例如 METER
 * @param host Modbus TCP 主机名或 IP 地址，不含端口，本机模拟器使用 127.0.0.1
 * @param port TCP 端口，范围 1 至 65535，本机模拟器使用 1502
 * @param unitId Modbus 单元标识，范围 0 至 255，模拟电表使用 1
 * @param enabled 是否启用，1 是，0 否，默认 1
 */
public record DeviceRequest(
        @NotBlank @Size(max = 64) String deviceCode,
        @NotBlank @Size(max = 100) String deviceName,
        @NotBlank @Size(max = 32) String deviceType,
        @NotBlank @Size(max = 255) @Pattern(regexp = "[a-zA-Z0-9._:-]+", message = "请填写主机名或 IP 地址") String host,
        @NotNull @Min(1) @Max(65535) Integer port,
        @NotNull @Min(0) @Max(255) Integer unitId,
        @Min(0) @Max(1) Byte enabled) {
    public DeviceRequest {
        enabled = enabled == null ? (byte) 1 : enabled;
    }
}
