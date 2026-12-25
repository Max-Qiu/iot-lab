package com.maxqiu.iotlab.server.vo;

import com.maxqiu.iotlab.server.entity.IotCollectTask;

/**
 * 采集任务配置。
 *
 * @param id 任务主键
 * @param deviceId 所属设备 ID
 * @param taskName 任务名称
 * @param intervalMs 采集周期，毫秒
 * @param timeoutMs 单次请求超时时间，毫秒
 * @param retryCount 失败后的额外重试次数
 * @param enabled 是否启用，1 是，0 否
 */
public record IotCollectTaskVO(
        Long id,
        Long deviceId,
        String taskName,
        Integer intervalMs,
        Integer timeoutMs,
        Integer retryCount,
        Byte enabled) {
    public static IotCollectTaskVO from(IotCollectTask task) {
        return new IotCollectTaskVO(
                task.getId(),
                task.getDeviceId(),
                task.getTaskName(),
                task.getIntervalMs(),
                task.getTimeoutMs(),
                task.getRetryCount(),
                task.getEnabled());
    }
}
