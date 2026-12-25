package com.maxqiu.iotlab.server.vo;

/**
 * TCP 连接测试结果。
 *
 * @param deviceId 设备 ID
 * @param connected 连接成功时为 true，失败时接口返回 502 或 504
 */
public record ConnectionResultVO(long deviceId, boolean connected) {
}
