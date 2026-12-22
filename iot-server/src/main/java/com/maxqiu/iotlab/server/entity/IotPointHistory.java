package com.maxqiu.iotlab.server.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import com.maxqiu.iotlab.server.telemetry.PointSample;
import com.maxqiu.iotlab.server.telemetry.PointSample.FailureType;
import com.maxqiu.iotlab.server.telemetry.PointSample.Quality;

import lombok.Getter;
import lombok.Setter;

/** 点位原始采集历史。 */
@Getter
@Setter
@TableName("iot_point_history")
public class IotPointHistory {
    /** 历史记录主键，同一毫秒内用作排序依据。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 样本 UUID，重发时保持不变。 */
    @TableField("sample_id")
    private String sampleId;

    /** 采集时所属设备 ID。 */
    @TableField("device_id")
    private Long deviceId;

    /** 点位 ID。 */
    @TableField("point_id")
    private Long pointId;

    /** 数值型工程值，布尔点、失败或超出定点数精度时为空。 */
    @TableField("numeric_value")
    private BigDecimal numericValue;

    /** 仅在 DECIMAL 无法精确表示时保存十进制原值。 */
    @TableField("numeric_text")
    private String numericText;

    /** 布尔型工程值，数值点或失败时为空。 */
    @TableField("boolean_value")
    private Boolean booleanValue;

    /** 原始字节的十六进制表示，未取得可信字节时为空。 */
    @TableField("raw_value")
    private String rawValue;

    /** 采集质量，GOOD 或 BAD。 */
    @TableField("quality")
    private Quality quality;

    /** 采集时间，UTC，精确到毫秒。 */
    @TableField("collected_at")
    private LocalDateTime collectedAt;

    /** 失败类别，成功时为空。 */
    @TableField("failure_type")
    private FailureType failureType;

    /** 失败原因，成功时为空。 */
    @TableField("failure_reason")
    private String failureReason;

    /** 数据库创建时间。 */
    @TableField("create_time")
    private LocalDateTime createTime;

    public static IotPointHistory from(PointSample sample) {
        IotPointHistory row = new IotPointHistory();
        row.setSampleId(sample.sampleId().toString());
        row.setDeviceId(sample.deviceId());
        row.setPointId(sample.pointId());
        if (sample.value() instanceof BigDecimal value) {
            // FLOAT32 经比例和偏移换算后可能超过 DECIMAL(65, 30)，避免溢出或将极小值舍入为零。
            BigDecimal normalized = value.stripTrailingZeros();
            if (normalized.scale() <= 30 && normalized.precision() - normalized.scale() <= 35) {
                row.setNumericValue(normalized);
            } else {
                row.setNumericText(value.toString());
            }
        } else if (sample.value() instanceof Boolean value) {
            row.setBooleanValue(value);
        }
        row.setRawValue(sample.raw());
        row.setQuality(sample.quality());
        row.setCollectedAt(LocalDateTime.ofInstant(sample.collectedAt(), ZoneOffset.UTC));
        row.setFailureType(sample.failureType());
        row.setFailureReason(sample.failureReason());
        return row;
    }

    /** 明细和汇总共用同一数值还原规则，防止遗漏超出定点数精度的读数。 */
    public BigDecimal engineeringNumber() {
        if (numericValue != null) {
            return numericValue.stripTrailingZeros();
        }
        return numericText == null ? null : new BigDecimal(numericText);
    }

    public PointSample toSample() {
        BigDecimal number = engineeringNumber();
        Object value = number == null ? booleanValue : number;
        return new PointSample(UUID.fromString(sampleId), deviceId, pointId, value, rawValue, quality,
                collectedAt.toInstant(ZoneOffset.UTC), failureType, failureReason);
    }
}
