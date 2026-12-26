package com.maxqiu.iotlab.server.entity;

import java.io.Serializable;
import java.time.LocalDateTime;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.activerecord.Model;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import lombok.experimental.Accessors;

/**
 * 设备表
 *
 * @author Max_Qiu
 */
@Getter
@Setter
@NoArgsConstructor
@ToString
@Accessors(chain = true)
@TableName("iot_device")
public class IotDevice extends Model<IotDevice> {

    /**
     * 设备主键
     */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /**
     * 设备编码
     */
    @TableField("device_code")
    private String deviceCode;

    /**
     * 设备名称
     */
    @TableField("device_name")
    private String deviceName;

    /**
     * 设备类别
     */
    @TableField("device_type")
    private String deviceType;

    /**
     * Modbus TCP 主机名或 IP 地址
     */
    @TableField("`host`")
    private String host;

    /**
     * Modbus TCP 端口，范围 1 至 65535
     */
    @TableField("`port`")
    private Integer port;

    /**
     * Modbus 单元标识，范围 0 至 255
     */
    @TableField("unit_id")
    private Integer unitId;

    /**
     * 是否启用，1 是，0 否
     */
    @TableField("enabled")
    private Byte enabled;

    /**
     * 通信状态，UNKNOWN、ONLINE、OFFLINE
     */
    @TableField("`status`")
    private String status;

    /**
     * 最近收到有效响应的时间，北京时间，精确到毫秒，尚未收到响应时为空
     */
    @TableField("last_seen_at")
    private LocalDateTime lastSeenAt;

    /** 最近成功采集到有效点位值的时间，北京时间，精确到毫秒，尚未成功时为空 */
    @TableField("last_success_at")
    private LocalDateTime lastSuccessAt;

    /** 连续通信失败次数，按读取尝试计数，收到有效响应后归零 */
    @TableField("consecutive_failure_count")
    private Long consecutiveFailureCount;

    /** 最近通信失败原因，尚未失败或通信恢复后为空 */
    @TableField("last_error")
    private String lastError;

    /** 连接配置版本，地址、端口、单元标识或启用状态变化时递增 */
    @TableField("connection_version")
    private Long connectionVersion;

    @Override
    public Serializable pkVal() {
        return this.id;
    }
}
