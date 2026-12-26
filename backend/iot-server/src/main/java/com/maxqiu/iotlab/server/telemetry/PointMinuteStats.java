package com.maxqiu.iotlab.server.telemetry;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 单个点位按北京时间划分的一个自然分钟内的数值统计，只包含查询范围内的有效读数。
 *
 * @param minuteStart 分钟起点，北京时间整分时刻
 * @param minValue 最小工程值
 * @param maxValue 最大工程值
 * @param averageValue 算术平均值，每条有效样本权重相同
 * @param validCount 有效数值样本数，不含失败和布尔样本
 */
public record PointMinuteStats(LocalDateTime minuteStart, BigDecimal minValue, BigDecimal maxValue,
                               BigDecimal averageValue, long validCount) {
}
