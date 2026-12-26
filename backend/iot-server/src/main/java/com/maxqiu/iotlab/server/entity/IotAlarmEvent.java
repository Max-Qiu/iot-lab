package com.maxqiu.iotlab.server.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;

/** 告警触发、确认与恢复事件。 */
@Getter
@Setter
@TableName("iot_alarm_event")
public class IotAlarmEvent {
    public enum Status {
        ACTIVE, RECOVERED
    }

    /** 告警事件主键。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 触发规则 ID。 */
    @TableField("rule_id")
    private Long ruleId;

    /** 触发时所属设备 ID。 */
    @TableField("device_id")
    private Long deviceId;

    /** 触发时监测点位 ID。 */
    @TableField("point_id")
    private Long pointId;

    /** 触发时的告警级别。 */
    @TableField("severity")
    private String severity;

    /** 告警状态，人工确认不改变活动或恢复状态。 */
    @TableField("`status`")
    private Status status;

    /** 触发样本采集时间，北京时间，精确到毫秒。 */
    @TableField("triggered_at")
    private LocalDateTime triggeredAt;

    /** 触发样本工程值。 */
    @TableField("trigger_value")
    private BigDecimal triggerValue;

    /** 恢复样本采集时间，北京时间，精确到毫秒，活动时为空。 */
    @TableField("recovered_at")
    private LocalDateTime recoveredAt;

    /** 恢复样本工程值，活动时为空。 */
    @TableField("recovered_value")
    private BigDecimal recoveredValue;

    /** 人工确认时间，北京时间，精确到毫秒，未确认时为空。 */
    @TableField("acknowledged_at")
    private LocalDateTime acknowledgedAt;

    /** 确认人，未确认时为空。 */
    @TableField("acknowledged_by")
    private String acknowledgedBy;

    /** 数据库生成的唯一索引列，活动时等于规则 ID，恢复后为空。 */
    @Setter(AccessLevel.NONE)
    @TableField(value = "active_rule_id", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Long activeRuleId;

    /** 数据库维护的创建时间。 */
    @TableField("create_time")
    private LocalDateTime createTime;

    /** 数据库维护的更新时间。 */
    @TableField("update_time")
    private LocalDateTime updateTime;
}
