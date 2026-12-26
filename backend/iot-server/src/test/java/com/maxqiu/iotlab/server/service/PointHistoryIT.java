package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;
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
import com.maxqiu.iotlab.server.telemetry.PointSample;
import com.maxqiu.iotlab.server.telemetry.PointSample.FailureType;

import lombok.RequiredArgsConstructor;

import static org.assertj.core.api.Assertions.assertThat;

/** 先执行 sql/schema.sql。使用独立点位 ID，历史写入随每个测试事务回滚。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "iot.collection.enabled=false")
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@RequiredArgsConstructor
@Transactional
class PointHistoryIT {
    private static final LocalDateTime FROM = LocalDateTime.parse("2026-12-22T23:59:59.123");
    private static final LocalDateTime TO = FROM.plusSeconds(1);

    private final PointHistoryStore history;
    private final JdbcTemplate jdbc;
    private final long pointId = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);

    @Test
    void retainsFirstVersionAcrossBatchAndReplay() {
        PointSample voltage = PointSample.good(1, pointId, new BigDecimal("220.5"), "08 9D", FROM);
        PointSample replay = new PointSample(voltage.sampleId(), 1, pointId, BigDecimal.ZERO, "00 00",
                PointSample.Quality.GOOD, FROM.plus(1, ChronoUnit.MILLIS), null, null);
        PointSample timeout = PointSample.bad(1, pointId, null, FROM.plus(900, ChronoUnit.MILLIS), FailureType.TIMEOUT,
                "响应超时");
        history.writeBatch(List.of());
        history.writeBatch(List.of(voltage, voltage));
        history.writeBatch(List.of(replay, timeout));

        assertThat(history.findByPoint(pointId, FROM, TO, 0, 10)).containsExactly(timeout, voltage);
        // 直接检查数据库中的北京时间字面值，避免读写两端时区错误相互抵消。
        String stored = jdbc.queryForObject("""
                SELECT DATE_FORMAT(collected_at, '%Y-%m-%d %H:%i:%s.%f')
                FROM iot_point_history WHERE sample_id = ?
                """, String.class, voltage.sampleId().toString());
        assertThat(stored).isEqualTo("2026-12-22 23:59:59.123000");
    }

    @Test
    void ordersLateAndSameMillisecondSamplesAcrossPages() {
        PointSample first = PointSample.good(1, pointId, true, "01", FROM.plus(1, ChronoUnit.MILLIS));
        PointSample second = PointSample.good(1, pointId, false, "00", first.collectedAt());
        PointSample late = PointSample.good(1, pointId, false, "00", FROM);
        history.writeBatch(List.of(first, second, PointSample.good(1, pointId + 1, true, "01", FROM)));
        history.writeBatch(List.of(late, PointSample.good(1, pointId, true, "01", TO),
                PointSample.good(1, pointId, true, "01", FROM.minus(1, ChronoUnit.MILLIS))));

        assertThat(history.findByPoint(pointId, FROM, TO, 0, 2)).containsExactly(second, first);
        assertThat(history.findByPoint(pointId, FROM, TO, 2, 2)).containsExactly(late);
        assertThat(history.findByPoint(pointId, FROM, TO, 3, 2)).isEmpty();
    }

    @Test
    void preservesExtremeFloatValuesAndFailedRawBytes() {
        PointSample high = PointSample.good(1, pointId, new BigDecimal("3.4028235E+38"), "7F 7F FF FF", FROM);
        PointSample low = PointSample.good(1, pointId, new BigDecimal("1.4E-45"), "00 00 00 01", FROM);
        PointSample failed = PointSample.bad(1, pointId, "7F C0 00 00", FROM, FailureType.DECODE, "非有限数");
        history.writeBatch(List.of(high, low, failed));

        assertThat(history.findByPoint(pointId, FROM, TO, 0, 10)).containsExactly(failed, low, high);
    }
}
