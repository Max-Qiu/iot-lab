package com.maxqiu.iotlab.server.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * 设备采集策略，当前通过接口手动执行单轮采集。
 *
 * @param deviceId 所属设备 ID，必须为正整数
 * @param taskName 任务名称，最长 100 个字符
 * @param intervalMs 计划采集周期，单位毫秒，必须大于 0
 * @param timeoutMs 单次连接或读取的超时时间，单位毫秒，必须大于 0
 * @param retryCount 失败后的额外重试次数，最小为 0，手动执行暂不重试
 * @param enabled 是否启用，1 是，0 否，默认 1
 */
public record CollectTaskRequest(
        @NotNull @Positive Long deviceId,
        @NotBlank @Size(max = 100) String taskName,
        @NotNull @Positive Integer intervalMs,
        @NotNull @Positive Integer timeoutMs,
        @NotNull @Min(0) Integer retryCount,
        @Min(0) @Max(1) Byte enabled) {
    public CollectTaskRequest {
        enabled = enabled == null ? (byte) 1 : enabled;
    }
}
