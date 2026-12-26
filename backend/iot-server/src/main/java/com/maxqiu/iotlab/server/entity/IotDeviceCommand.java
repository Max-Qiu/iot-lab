package com.maxqiu.iotlab.server.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Getter;
import lombok.Setter;

/** 模拟设备写入命令与审计。 */
@Getter
@Setter
@TableName("iot_device_command")
public class IotDeviceCommand {
    public enum Status {
        PENDING, SUCCESS, FAILED, REJECTED, UNKNOWN
    }

    /** 设备命令主键。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 全局幂等请求标识，区分大小写，最长 64 个字符。 */
    @TableField("request_id")
    private String requestId;

    /** 请求的设备 ID。 */
    @TableField("device_id")
    private Long deviceId;

    /** 请求的点位 ID。 */
    @TableField("point_id")
    private Long pointId;

    /** 请求写入的工程值。 */
    @TableField("target_value")
    private BigDecimal targetValue;

    /** 服务端认证的发起人，未认证的拒绝请求可为空。 */
    @TableField("requested_by")
    private String requestedBy;

    /** 收到请求的时间，北京时间，精确到毫秒。 */
    @TableField("requested_at")
    private LocalDateTime requestedAt;

    /** 处理状态，UNKNOWN 表示无法判断设备是否执行。 */
    @TableField("`status`")
    private Status status;

    /** 设备响应或处理结果说明，待处理时可为空。 */
    @TableField("response")
    private String response;

    /** 本次处理完成时间，北京时间，精确到毫秒，待处理时为空。 */
    @TableField("completed_at")
    private LocalDateTime completedAt;

    /** 数据库维护的创建时间。 */
    @TableField("create_time")
    private LocalDateTime createTime;

    /** 数据库维护的更新时间。 */
    @TableField("update_time")
    private LocalDateTime updateTime;
}
