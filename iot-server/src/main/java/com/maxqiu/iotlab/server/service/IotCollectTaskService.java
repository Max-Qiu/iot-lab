package com.maxqiu.iotlab.server.service;

import org.springframework.stereotype.Service;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.mapper.IotCollectTaskMapper;

/**
 * 采集任务表 服务类
 *
 * @author Max_Qiu
 */
@Service
public class IotCollectTaskService extends ServiceImpl<IotCollectTaskMapper, IotCollectTask> {

}
