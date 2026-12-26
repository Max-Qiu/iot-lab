package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.maxqiu.iotlab.server.entity.IotPointHistory;
import com.maxqiu.iotlab.server.telemetry.PointSample;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class IotPointHistoryServiceTest {
    private final IotPointHistoryService history = new IotPointHistoryService();

    @Test
    void validatesBoundsBeforeAccessingDatabase() {
        LocalDateTime from = LocalDateTime.of(1970, 1, 1, 0, 0);
        LocalDateTime to = from.plus(1, ChronoUnit.MILLIS);
        history.writeBatch(List.of());
        assertThrows(IllegalArgumentException.class, () -> history.findByPoint(0, from, to, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> history.findByPoint(1, from, to, -1, 1));
        assertThrows(IllegalArgumentException.class, () -> history.findByPoint(1, from, to, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> history.findByPoint(1, from, from, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> history.findByPoint(1, to, from, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> history.findByPoint(1, from.plusNanos(1), to, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> history.summarizeByMinute(0, from, to));
        assertThrows(IllegalArgumentException.class, () -> history.summarizeByMinute(1, from, from));
        assertThrows(IllegalArgumentException.class, () -> history.summarizeByMinute(1, from, to.plusNanos(1)));
    }

    @Test
    void usesDecimalOnlyWhenTheValueFitsExactly() {
        for (String value : List.of("0", "-1E+34", "1E-30", "220.500000000000")) {
            IotPointHistory row = historyRow(value);
            assertThat(row.getNumericValue()).isEqualByComparingTo(value);
            assertThat(row.getNumericText()).isNull();
        }
        for (String value : List.of("1E+35", "-1E-31")) {
            IotPointHistory row = historyRow(value);
            assertThat(row.getNumericValue()).isNull();
            assertThat(row.getNumericText()).isEqualTo(value);
            assertThat(row.toSample().value()).isEqualTo(new BigDecimal(value));
        }
    }

    private static IotPointHistory historyRow(String value) {
        return IotPointHistory
                .from(PointSample.good(1, 101, new BigDecimal(value), null, LocalDateTime.of(1970, 1, 1, 0, 0)));
    }
}
