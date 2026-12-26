package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.maxqiu.iotlab.server.telemetry.PointMinuteStats;

import static org.assertj.core.api.Assertions.assertThat;

class MinuteAccumulatorTest {
    @Test
    void emptyInputDoesNotCreateZeroReadings() {
        MinuteAccumulator accumulator = new MinuteAccumulator();
        assertThat(accumulator.finish()).isEmpty();
    }

    @Test
    void averagesSamplesEquallyAcrossIrregularIntervalsAndResetsOnMinuteChange() {
        MinuteAccumulator accumulator = new MinuteAccumulator();
        LocalDateTime start = LocalDateTime.parse("2026-12-22T08:00:00");
        accumulator.add(start, BigDecimal.ZERO);
        accumulator.add(start.plus(1, ChronoUnit.MILLIS), BigDecimal.ZERO);
        accumulator.add(start.plus(59999, ChronoUnit.MILLIS), BigDecimal.ONE);
        accumulator.add(start.plusSeconds(120), BigDecimal.TEN);
        List<PointMinuteStats> result = accumulator.finish();

        assertThat(result).containsExactly(
                new PointMinuteStats(start, BigDecimal.ZERO, BigDecimal.ONE,
                        new BigDecimal("0.3333333333333333333333333333333333"), 3),
                new PointMinuteStats(start.plusSeconds(120), BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, 1));
    }
}
