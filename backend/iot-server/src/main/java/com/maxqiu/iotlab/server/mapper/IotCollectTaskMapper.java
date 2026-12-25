package com.maxqiu.iotlab.server.mapper;

import java.util.List;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.apache.ibatis.annotations.Select;

import com.maxqiu.iotlab.server.entity.IotCollectTask;

/**
 * 采集任务表 Mapper 接口
 *
 * @author Max_Qiu
 */
public interface IotCollectTaskMapper extends BaseMapper<IotCollectTask> {
    /** 同一任务关联多个点位时只返回一次，排除直接写库造成的跨设备关联和无效周期。 */
    @Select("""
            SELECT t.id, t.device_id, t.interval_ms, COALESCE(t.retry_count, 0) AS retry_count
            FROM iot_collect_task t
            JOIN iot_device d ON d.id = t.device_id AND d.enabled = 1
            WHERE t.enabled = 1 AND t.interval_ms > 0 AND t.timeout_ms > 0
              AND COALESCE(t.retry_count, 0) >= 0
              AND EXISTS (
                  SELECT 1 FROM iot_point p
                  WHERE p.device_id = t.device_id AND p.collect_task_id = t.id AND p.enabled = 1
              )
            ORDER BY t.id
            """)
    List<IotCollectTask> listSchedulable();
}
