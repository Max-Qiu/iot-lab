package com.maxqiu.iotlab.server.vo;

/**
 * 接口错误响应。
 *
 * @param status HTTP 状态码
 * @param message 请求校验、业务冲突或设备通信的错误说明
 */
public record ApiErrorVO(int status, String message) {
}
