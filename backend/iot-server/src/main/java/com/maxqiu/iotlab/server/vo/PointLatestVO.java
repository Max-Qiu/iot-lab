package com.maxqiu.iotlab.server.vo;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import com.fasterxml.jackson.annotation.JsonFormat;

import com.maxqiu.iotlab.server.service.TelemetryQueryService.PointReading;
import com.maxqiu.iotlab.server.telemetry.LatestPointValue;
import com.maxqiu.iotlab.server.telemetry.PointSample;

/**
 * 点位最新状态，尚无采集记录时仅返回点位配置，其余字段为 null。
 *
 * @param pointId 点位 ID
 * @param pointCode 点位编码
 * @param pointName 点位名称
 * @param unit 工程单位，可为空
 * @param value 最后有效工程值或布尔值，从未成功时为空
 * @param collectedAt 最后有效采集时间，北京时间，精确到毫秒，从未成功时为空
 * @param quality 查询时的展示质量，GOOD、BAD 或 STALE
 * @param lastAttemptAt 最近一次尝试时间，北京时间，精确到毫秒
 * @param lastQuality 最近一次尝试的质量，GOOD 或 BAD
 * @param failureType 最近一次尝试的失败类别，成功时为空
 * @param failureReason 最近一次尝试的失败原因，成功时为空
 */
public record PointLatestVO(
        long pointId, String pointCode, String pointName, String unit, Object value,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss.SSS") LocalDateTime collectedAt,
        LatestPointValue.Quality quality,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss.SSS") LocalDateTime lastAttemptAt,
        PointSample.Quality lastQuality, PointSample.FailureType failureType, String failureReason) {
    public static PointLatestVO from(PointReading reading) {
        LatestPointValue state = reading.latest();
        if (state == null) {
            return new PointLatestVO(reading.pointId(), reading.pointCode(), reading.pointName(), reading.unit(),
                    null, null, null, null, null, null, null);
        }
        ZoneId zone = ZoneId.systemDefault();
        LocalDateTime collectedAt = state.lastGoodAtMs() == null ? null
                : LocalDateTime.ofInstant(Instant.ofEpochMilli(state.lastGoodAtMs()), zone);
        LocalDateTime lastAttemptAt = LocalDateTime.ofInstant(Instant.ofEpochMilli(state.lastAttemptAtMs()), zone);
        return new PointLatestVO(reading.pointId(), reading.pointCode(), reading.pointName(), reading.unit(),
                state.lastGoodValue(), collectedAt, reading.quality(), lastAttemptAt,
                state.lastQuality(), state.failureType(), state.failureReason());
    }
}
