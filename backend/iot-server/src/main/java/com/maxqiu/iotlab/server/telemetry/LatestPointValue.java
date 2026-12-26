package com.maxqiu.iotlab.server.telemetry;

import java.math.BigDecimal;

/**
 * Redis 中每个点位的最新状态。过期只影响查询结果，不能覆盖采集时的质量。
 *
 * @param numericValue 最后有效数值，布尔点或从未成功时为空
 * @param booleanValue 最后有效布尔值，数值点或从未成功时为空
 * @param lastGoodAtMs 最后有效采集时间，Unix 时间戳毫秒，从未成功时为空
 * @param lastAttemptAtMs 最近一次采集尝试的 Unix 时间戳毫秒
 * @param lastQuality 最近一次尝试的质量，GOOD 或 BAD
 * @param failureType 最近一次尝试的失败类别，成功时为空
 * @param failureReason 最近一次尝试的失败原因，成功时为空
 */
public record LatestPointValue(BigDecimal numericValue, Boolean booleanValue, Long lastGoodAtMs,
                               long lastAttemptAtMs, PointSample.Quality lastQuality,
                               PointSample.FailureType failureType, String failureReason) {
    private static final long FRESH_PERIODS = 5L;

    public enum Quality {
        GOOD, BAD, STALE
    }

    public Object lastGoodValue() {
        return numericValue != null ? numericValue : booleanValue;
    }

    /** 以最后有效值计龄，连续失败不能延长旧值的有效期。从未成功时只判断失败信息的新鲜度。 */
    public Quality qualityAt(long nowMs, Integer intervalMs) {
        long referenceMs = lastGoodAtMs == null ? lastAttemptAtMs : lastGoodAtMs;
        if (intervalMs == null || intervalMs <= 0 || nowMs - referenceMs > FRESH_PERIODS * intervalMs) {
            return Quality.STALE;
        }
        return lastQuality == PointSample.Quality.GOOD ? Quality.GOOD : Quality.BAD;
    }
}
