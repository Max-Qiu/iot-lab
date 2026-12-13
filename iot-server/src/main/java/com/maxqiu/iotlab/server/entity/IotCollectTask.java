package com.maxqiu.iotlab.server.entity;

import java.io.Serializable;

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
 * 采集任务表
 *
 * @author Max_Qiu
 */
@Getter
@Setter
@NoArgsConstructor
@ToString
@Accessors(chain = true)
@TableName("iot_collect_task")
public class IotCollectTask extends Model<IotCollectTask> {

    /**
     * 任务主键
     */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /**
     * 所属设备 ID
     */
    @TableField("device_id")
    private Long deviceId;

    /**
     * 任务名称
     */
    @TableField("task_name")
    private String taskName;

    /**
     * 采集周期，毫秒
     */
    @TableField("interval_ms")
    private Integer intervalMs;

    /**
     * 单次请求超时时间，毫秒
     */
    @TableField("timeout_ms")
    private Integer timeoutMs;

    /**
     * 失败后的额外重试次数
     */
    @TableField("retry_count")
    private Integer retryCount;

    /**
     * 是否启用，1 是，0 否
     */
    @TableField("enabled")
    private Byte enabled;

    @Override
    public Serializable pkVal() {
        return this.id;
    }
}
