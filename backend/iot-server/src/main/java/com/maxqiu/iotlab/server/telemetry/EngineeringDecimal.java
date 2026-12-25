package com.maxqiu.iotlab.server.telemetry;

import java.math.BigDecimal;

/** 历史和告警表共用 DECIMAL(65, 30)，入库前避免溢出或静默舍入。 */
public final class EngineeringDecimal {
    private EngineeringDecimal() {
    }

    /** 去除无意义的末尾零，无法精确存储时返回 null。 */
    public static BigDecimal normalize(BigDecimal value) {
        BigDecimal normalized = value.stripTrailingZeros();
        return normalized.scale() <= 30 && normalized.precision() - normalized.scale() <= 35 ? normalized : null;
    }
}
