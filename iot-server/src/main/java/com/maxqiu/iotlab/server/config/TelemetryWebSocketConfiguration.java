package com.maxqiu.iotlab.server.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import com.maxqiu.iotlab.server.websocket.TelemetryWebSocketHandler;

import lombok.RequiredArgsConstructor;

/** 使用 Spring 默认的同源校验，只开放只读遥测通道。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableWebSocket
@EnableScheduling
@RequiredArgsConstructor
public class TelemetryWebSocketConfiguration implements WebSocketConfigurer {
    /** 设备总览和单设备快照推送处理器。 */
    private final TelemetryWebSocketHandler handler;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, "/ws/telemetry");
    }
}
