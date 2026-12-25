package com.maxqiu.iotlab.server.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.maxqiu.iotlab.protocol.ModbusReader;
import com.maxqiu.iotlab.protocol.ProtocolClientFactory;

import jakarta.annotation.PreDestroy;

/** 只将工厂注册为单例，各设备的连接参数由调用方在建连时传入。 */
@Configuration(proxyBeanMethods = false)
public class ProtocolClientConfiguration {
    @Bean
    public ProtocolClientFactory protocolClientFactory() {
        return ModbusReader::new;
    }

    @PreDestroy
    void releaseSharedResources() {
        ModbusReader.releaseSharedResources();
    }
}
