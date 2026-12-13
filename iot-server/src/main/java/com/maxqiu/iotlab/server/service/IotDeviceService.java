package com.maxqiu.iotlab.server.service;

import org.springframework.stereotype.Service;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.mapper.IotDeviceMapper;

/**
 * 设备表 服务类
 *
 * @author Max_Qiu
 */
@Service
public class IotDeviceService extends ServiceImpl<IotDeviceMapper, IotDevice> {

}
