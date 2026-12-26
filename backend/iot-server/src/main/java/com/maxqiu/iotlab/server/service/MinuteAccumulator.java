package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import com.maxqiu.iotlab.server.telemetry.PointMinuteStats;

/** 每次查询独立创建，按采集时间升序接收读数，只保留当前分钟的累加状态和已完成的统计结果。 */
final class MinuteAccumulator {
    private final List<PointMinuteStats> results = new ArrayList<>();
    private LocalDateTime minuteStart;
    private BigDecimal min;
    private BigDecimal max;
    private BigDecimal sum;
    private long count;

    void add(LocalDateTime collectedAt, BigDecimal value) {
        LocalDateTime minute = collectedAt.truncatedTo(ChronoUnit.MINUTES);
        if (!minute.equals(minuteStart)) {
            flush();
            minuteStart = minute;
            min = value;
            max = value;
            sum = value;
            count = 1;
            return;
        }
        min = min.min(value);
        max = max.max(value);
        sum = sum.add(value);
        count++;
    }

    List<PointMinuteStats> finish() {
        flush();
        return results;
    }

    private void flush() {
        if (count == 0) {
            return;
        }
        BigDecimal divisor = BigDecimal.valueOf(count);
        BigDecimal average;
        try {
            // 有限小数保留全部精度，只有无限循环小数才舍入。
            average = sum.divide(divisor);
        } catch (ArithmeticException nonTerminating) {
            average = sum.divide(divisor, MathContext.DECIMAL128);
        }
        results.add(new PointMinuteStats(minuteStart, min, max, average, count));
        count = 0;
    }
}
