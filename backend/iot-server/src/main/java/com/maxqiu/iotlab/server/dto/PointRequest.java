package com.maxqiu.iotlab.server.dto;

import java.math.BigDecimal;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * 点位所属设备由创建路径确定。数值点位必须提供字节顺序、比例和偏移量，BOOL 须省略这三项或填 null。
 *
 * @param pointCode 点位编码，同一设备内唯一，最长 64 个字符
 * @param pointName 点位名称，最长 100 个字符
 * @param collectTaskId 同一设备下的任务 ID，可为空，完整更新时省略表示解除任务分配
 * @param functionCode 读取功能码，1 和 2 用于 BOOL，3 和 4 用于数值
 * @param registerAddress 零基地址，范围 0 至 65535，32 位点位的起始地址最大为 65534
 * @param dataType 数据类型，可选 BOOL、INT16、UINT16、UINT32、FLOAT32
 * @param byteOrder 字节顺序，16 位用 ABCD，32 位可选 ABCD、BADC、CDAB、DCBA
 * @param scaleFactor 比例，工程值等于解码值乘以比例再加偏移量，无缩放时填 1
 * @param valueOffset 偏移量，无偏移时填 0
 * @param unit 工程单位，例如 V 或 A，可为空
 * @param enabled 是否参与任务采集，1 是，0 否，默认 1
 * @param writable 写权限标记，1 是，0 否，默认 0。功能码 2 和 4 只允许填 0
 */
public record PointRequest(
        @NotBlank @Size(max = 64) String pointCode,
        @NotBlank @Size(max = 100) String pointName,
        @Positive Long collectTaskId,
        @NotNull @Min(1) @Max(4) Integer functionCode,
        @NotNull @Min(0) @Max(65535) Integer registerAddress,
        @NotBlank String dataType,
        String byteOrder,
        @Digits(integer = 12, fraction = 12) BigDecimal scaleFactor,
        @Digits(integer = 12, fraction = 12) BigDecimal valueOffset,
        @Size(max = 32) String unit,
        @Min(0) @Max(1) Byte enabled,
        @Min(0) @Max(1) Byte writable) {
    public PointRequest {
        enabled = enabled == null ? (byte) 1 : enabled;
        writable = writable == null ? (byte) 0 : writable;
    }
}
