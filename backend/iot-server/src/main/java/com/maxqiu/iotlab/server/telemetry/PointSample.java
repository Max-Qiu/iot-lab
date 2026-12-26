package com.maxqiu.iotlab.server.telemetry;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * 单个点位在一次采集中的结果。交付或重发时应沿用原样本 ID 和时间。
 *
 * @param sampleId 样本唯一标识
 * @param deviceId 所属设备 ID
 * @param pointId 点位 ID
 * @param value 换算后的 BigDecimal 或 Boolean，失败时为 null
 * @param raw 点位原始数据的十六进制表示，未取得可信字节时为 null
 * @param quality 本次采集质量，过期状态由最新值查询按时间判断
 * @param collectedAt 收到读取块或确认失败的北京时间，精确到毫秒
 * @param failureType 失败类别，成功时为 null
 * @param failureReason 失败原因，成功时为 null
 */
public record PointSample(UUID sampleId, long deviceId, long pointId, Object value, String raw,
                          Quality quality, LocalDateTime collectedAt, FailureType failureType, String failureReason) {
    public enum Quality {
        GOOD, BAD
    }

    public enum FailureType {
        CONNECTION, TIMEOUT, COMMUNICATION, DEVICE_RESPONSE, INVALID_RESPONSE, DECODE, CONFIGURATION, NOT_READ
    }

    public PointSample {
        Objects.requireNonNull(sampleId, "样本 ID 不能为空");
        Objects.requireNonNull(quality, "采集质量不能为空");
        collectedAt = collectedAt.truncatedTo(ChronoUnit.MILLIS);
        if (quality == Quality.GOOD) {
            if (!(value instanceof BigDecimal || value instanceof Boolean) || failureType != null || failureReason != null) {
                throw new IllegalArgumentException("有效样本必须有数值或布尔值，且不能包含失败信息");
            }
        } else if (value != null || failureType == null || failureReason == null || failureReason.isBlank()) {
            throw new IllegalArgumentException("失败样本必须记录失败类别和原因，且不能携带工程值");
        }
    }

    public static PointSample good(long deviceId, long pointId, Object value, String raw, LocalDateTime collectedAt) {
        return new PointSample(UUID.randomUUID(), deviceId, pointId, value, raw, Quality.GOOD, collectedAt, null, null);
    }

    public static PointSample bad(long deviceId, long pointId, String raw, LocalDateTime collectedAt,
                                  FailureType type, String reason) {
        return new PointSample(UUID.randomUUID(), deviceId, pointId, null, raw, Quality.BAD, collectedAt, type, reason);
    }
}
