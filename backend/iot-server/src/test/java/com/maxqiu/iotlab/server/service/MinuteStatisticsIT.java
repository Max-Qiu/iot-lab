package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestConstructor;
import org.springframework.transaction.annotation.Transactional;

import org.junit.jupiter.api.Test;

import com.maxqiu.iotlab.server.telemetry.PointHistoryStore;
import com.maxqiu.iotlab.server.telemetry.PointMinuteStats;
import com.maxqiu.iotlab.server.telemetry.PointSample;
import com.maxqiu.iotlab.server.telemetry.PointSample.FailureType;

import lombok.RequiredArgsConstructor;

import static org.assertj.core.api.Assertions.assertThat;

/** 在同一个可回滚事务里对照原始明细、手算结果和独立 SQL 聚合结果。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "iot.collection.enabled=false")
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@RequiredArgsConstructor
@Transactional
class MinuteStatisticsIT {
    private static final LocalDateTime START = LocalDateTime.parse("2026-12-22T08:00:00");
    private final long pointId = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
    private final PointHistoryStore history;
    private final JdbcTemplate jdbc;

    @Test
    void agreesWithKnownVoltageReadingsAndSqlAfterLateDelivery() {
        PointSample first = number(START, "220");
        PointSample bad = PointSample.bad(1, pointId, null, START.plusSeconds(20), FailureType.TIMEOUT, "响应超时");
        history.writeBatch(
                List.of(first, number(START.plusSeconds(10), "222"), bad, number(START.plusSeconds(40), "224"),
                        number(START.plusSeconds(50), "226"), number(START.plusSeconds(60), "230")));
        LocalDateTime end = START.plusSeconds(120);
        List<PointMinuteStats> before = history.summarizeByMinute(pointId, START, end);
        assertStats(before.getFirst(), START, "220", "226", "223", 4);

        // 重发首条并补入迟到的第 30 秒样本，查询同一窗口应只多算一次。
        history.writeBatch(List.of(first, number(START.plusSeconds(30), "218")));
        List<PointMinuteStats> result = history.summarizeByMinute(pointId, START, end);
        assertThat(result).hasSize(2);
        assertStats(result.getFirst(), START, "218", "226", "222", 5);
        assertStats(result.getLast(), START.plusSeconds(60), "230", "230", "230", 1);

        // 本组读数均能精确存入 DECIMAL，直接用 MySQL 的聚合函数复算。
        List<PointMinuteStats> sql = jdbc.query("""
                SELECT DATE_FORMAT(collected_at, '%Y-%m-%dT%H:%i:00') AS minute_start,
                       MIN(numeric_value), MAX(numeric_value), AVG(numeric_value), COUNT(numeric_value)
                FROM iot_point_history
                WHERE point_id = ? AND collected_at >= ? AND collected_at < ? AND quality = 'GOOD'
                GROUP BY minute_start ORDER BY minute_start
                """,
                (ResultSet rows, int rowNumber) -> new PointMinuteStats(LocalDateTime.parse(rows.getString(1)),
                        rows.getBigDecimal(2), rows.getBigDecimal(3), rows.getBigDecimal(4), rows.getLong(5)),
                pointId, START, end);
        assertThat(sql).usingRecursiveComparison().withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .isEqualTo(result);
        List<PointSample> raw = history.findByPoint(pointId, START, end, 0, 20);
        assertThat(raw).hasSize(7).contains(bad);
    }

    @Test
    void respectsPartialMinutesAcrossMidnightAndSkipsEmptyBuckets() {
        LocalDateTime midnight = LocalDateTime.parse("2026-12-23T00:00:00");
        LocalDateTime from = midnight.minus(1, ChronoUnit.MILLIS);
        LocalDateTime to = midnight.plusSeconds(120).plus(1, ChronoUnit.MILLIS);
        history.writeBatch(List.of(number(from.minus(1, ChronoUnit.MILLIS), "-999"), number(from, "-2"),
                number(midnight, "0"), number(midnight, "4"),
                PointSample.bad(1, pointId, null, midnight.plusSeconds(60), FailureType.TIMEOUT, "响应超时"),
                PointSample.good(1, pointId, false, "00", midnight.plusSeconds(61)),
                PointSample.good(1, pointId + 1, BigDecimal.TEN, null, midnight.plusSeconds(62)),
                number(to.minus(1, ChronoUnit.MILLIS), "7.5"), number(to, "999")));
        List<PointMinuteStats> result = history.summarizeByMinute(pointId, from, to);
        assertThat(result).hasSize(3);
        assertStats(result.get(0), midnight.minusSeconds(60), "-2", "-2", "-2", 1);
        assertStats(result.get(1), midnight, "0", "4", "2", 2);
        assertStats(result.get(2), midnight.plusSeconds(120), "7.5", "7.5", "7.5", 1);
        assertThat(history.summarizeByMinute(pointId, midnight.plusSeconds(60), midnight.plusSeconds(120))).isEmpty();
    }

    @Test
    void includesBothDecimalAndTextWithoutRoundingIntermediateSum() {
        history.writeBatch(List.of(number(START, "3.4028235E+38"), number(START, "-3.4028235E+38"),
                number(START, "1.4E-45"), number(START, "2")));
        List<PointMinuteStats> result = history.summarizeByMinute(pointId, START, START.plusSeconds(60));
        assertThat(result).hasSize(1);
        assertStats(result.getFirst(), START, "-3.4028235E+38", "3.4028235E+38",
                "0.50000000000000000000000000000000000000000000035", 4);
    }

    private PointSample number(LocalDateTime at, String value) {
        return PointSample.good(1, pointId, new BigDecimal(value), null, at);
    }

    private static void assertStats(PointMinuteStats stats, LocalDateTime minute, String min, String max,
            String average, long count) {
        assertThat(stats.minuteStart()).isEqualTo(minute);
        assertThat(stats.minValue()).isEqualByComparingTo(min);
        assertThat(stats.maxValue()).isEqualByComparingTo(max);
        assertThat(stats.averageValue()).isEqualByComparingTo(average);
        assertThat(stats.validCount()).isEqualTo(count);
    }
}
