package com.maxqiu.iotlab.server.service;

import org.springframework.stereotype.Service;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.maxqiu.iotlab.server.entity.IotPoint;
import com.maxqiu.iotlab.server.mapper.IotPointMapper;

/**
 * 设备点位表 服务类
 *
 * @author Max_Qiu
 */
@Service
public class IotPointService extends ServiceImpl<IotPointMapper, IotPoint> {

}
