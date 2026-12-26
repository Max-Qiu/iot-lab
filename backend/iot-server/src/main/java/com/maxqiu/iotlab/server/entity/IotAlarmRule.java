package com.maxqiu.iotlab.server.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Getter;
import lombok.Setter;

/** 点位阈值告警规则。 */
@Getter
@Setter
@TableName("iot_alarm_rule")
public class IotAlarmRule {
    /** 告警规则主键。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 监测点位 ID。 */
    @TableField("point_id")
    private Long pointId;

    /** 告警规则名称。 */
    @TableField("rule_name")
    private String ruleName;

    /** 触发比较符，{@code >} 表示超过上限，{@code <} 表示低于下限。 */
    @TableField("`operator`")
    private String operator;

    /** 触发阈值，使用点位工程单位。 */
    @TableField("threshold_value")
    private BigDecimal thresholdValue;

    /** 恢复阈值，上限告警降至该值或以下恢复，下限告警升至该值或以上恢复。 */
    @TableField("recovery_value")
    private BigDecimal recoveryValue;

    /** 告警级别。 */
    @TableField("severity")
    private String severity;

    /** 是否启用，1 是，0 否，默认启用。 */
    @TableField("enabled")
    private Byte enabled;

    /** 最近判定的有效样本采集时间，北京时间，精确到毫秒，尚未判定时为空。 */
    @TableField("last_evaluated_at")
    private LocalDateTime lastEvaluatedAt;

    /** 数据库维护的创建时间。 */
    @TableField("create_time")
    private LocalDateTime createTime;

    /** 数据库维护的更新时间。 */
    @TableField("update_time")
    private LocalDateTime updateTime;
}
