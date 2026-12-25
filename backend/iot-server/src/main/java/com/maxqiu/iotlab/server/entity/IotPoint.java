package com.maxqiu.iotlab.server.entity;

import java.io.Serializable;
import java.math.BigDecimal;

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
 * 设备点位表
 *
 * @author Max_Qiu
 */
@Getter
@Setter
@NoArgsConstructor
@ToString
@Accessors(chain = true)
@TableName("iot_point")
public class IotPoint extends Model<IotPoint> {

    /**
     * 点位主键
     */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /**
     * 所属设备 ID
     */
    @TableField("device_id")
    private Long deviceId;

    /**
     * 采集任务 ID，留空表示仅手动试读
     */
    @TableField("collect_task_id")
    private Long collectTaskId;

    /**
     * 点位编码
     */
    @TableField("point_code")
    private String pointCode;

    /**
     * 点位名称
     */
    @TableField("point_name")
    private String pointName;

    /**
     * 读取功能码，范围 1 至 4，例如 3 表示 FC03
     */
    @TableField("function_code")
    private Integer functionCode;

    /**
     * 零基起始地址，范围 0 至 65535，32 位点位最大为 65534
     */
    @TableField("register_address")
    private Integer registerAddress;

    /**
     * 数据类型，BOOL、INT16、UINT16、UINT32 或 FLOAT32
     */
    @TableField("data_type")
    private String dataType;

    /**
     * 字节顺序，BOOL 留空
     */
    @TableField("byte_order")
    private String byteOrder;

    /**
     * 比例，BOOL 留空
     */
    @TableField("scale_factor")
    private BigDecimal scaleFactor;

    /**
     * 偏移量，BOOL 留空
     */
    @TableField("value_offset")
    private BigDecimal valueOffset;

    /**
     * 工程单位，例如 V 或 A，可为空
     */
    @TableField("unit")
    private String unit;

    /**
     * 是否启用，1 是，0 否
     */
    @TableField("enabled")
    private Byte enabled;

    /**
     * 是否允许写入，1 是，0 否
     */
    @TableField("writable")
    private Byte writable;

    @Override
    public Serializable pkVal() {
        return this.id;
    }
}
