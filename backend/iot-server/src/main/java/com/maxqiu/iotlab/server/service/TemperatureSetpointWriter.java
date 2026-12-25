package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;

import org.springframework.stereotype.Component;

import com.maxqiu.iotlab.protocol.ProtocolException;
import com.maxqiu.iotlab.protocol.TemperatureSimulator;

/** 只向固定的本机模拟器发送一次写请求，不接收客户端指定的连接参数。 */
@Component
class TemperatureSetpointWriter {
    BigDecimal writeAndVerify(BigDecimal targetValue, int timeoutMs) throws ProtocolException {
        return TemperatureSimulator.writeAndVerify(targetValue, timeoutMs);
    }
}
