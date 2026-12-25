package com.maxqiu.iotlab.server.service;

import java.util.List;

import com.maxqiu.iotlab.protocol.ProtocolException;
import com.maxqiu.iotlab.server.telemetry.PointSample;

/**
 * 调度器按本次通信结果决定是否重试，确认本轮结束后才交付样本。
 *
 * @param samples 本次尝试中各点位的结果
 * @param failure 导致会话中断的协议异常，正常完成或只有局部错误时为 null
 */
record CollectionAttempt(List<PointSample> samples, ProtocolException failure) {
    CollectionAttempt {
        samples = List.copyOf(samples);
    }
}
