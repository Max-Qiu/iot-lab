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

    /** 收到合法的异常响应或解码失败时，会话可能正常结束，但本次采集仍不算成功。 */
    String pollResult() {
        if (failure != null) {
            return failure.getKind().name();
        }
        if (samples.isEmpty()) {
            return "EMPTY";
        }
        for (PointSample sample : samples) {
            if (sample.quality() == PointSample.Quality.BAD) {
                return sample.failureType().name();
            }
        }
        return "GOOD";
    }
}
