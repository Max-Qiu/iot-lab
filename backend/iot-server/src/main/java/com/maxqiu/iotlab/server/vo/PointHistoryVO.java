package com.maxqiu.iotlab.server.vo;

import java.time.LocalDateTime;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;

import com.maxqiu.iotlab.server.telemetry.PointSample;

/**
 * 点位的一条原始采集记录。
 *
 * @param sampleId 样本 UUID，重发时保持不变
 * @param deviceId 采集时所属设备 ID
 * @param pointId 点位 ID
 * @param value 本次工程值或布尔值，失败时为空
 * @param rawHex 原始字节的十六进制表示，未取得可信字节时为空
 * @param quality 采集质量，GOOD 或 BAD
 * @param collectedAt 采集时间，北京时间，精确到毫秒
 * @param failureType 失败类别，成功时为空
 * @param failureReason 失败原因，成功时为空
 */
public record PointHistoryVO(
        UUID sampleId, long deviceId, long pointId, Object value, String rawHex, PointSample.Quality quality,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss.SSS") LocalDateTime collectedAt,
        PointSample.FailureType failureType, String failureReason) {
    public static PointHistoryVO from(PointSample sample) {
        return new PointHistoryVO(sample.sampleId(), sample.deviceId(), sample.pointId(), sample.value(),
                sample.raw(), sample.quality(), sample.collectedAt(),
                sample.failureType(), sample.failureReason());
    }
}
