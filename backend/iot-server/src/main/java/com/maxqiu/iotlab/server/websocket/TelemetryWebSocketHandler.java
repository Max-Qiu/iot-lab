package com.maxqiu.iotlab.server.websocket;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import tools.jackson.databind.ObjectMapper;

import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.service.IotDeviceService;
import com.maxqiu.iotlab.server.service.TelemetryQueryService;
import com.maxqiu.iotlab.server.service.TelemetryQueryService.DeviceSnapshot;
import com.maxqiu.iotlab.server.vo.IotDeviceVO;
import com.maxqiu.iotlab.server.vo.IotPointVO;
import com.maxqiu.iotlab.server.vo.PointLatestVO;

import jakarta.annotation.PreDestroy;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 单连接固定订阅一个页面。独立查询和发送，不在采集线程上等待浏览器。 */
@Component
@RequiredArgsConstructor
@Slf4j
public class TelemetryWebSocketHandler extends TextWebSocketHandler {
    private static final long OVERVIEW = 0L;
    private final IotDeviceService devices;
    private final TelemetryQueryService queries;
    private final ObjectMapper mapper;
    private final Map<WebSocketSession, Long> subscriptions = new ConcurrentHashMap<>();
    private final Set<Long> pending = ConcurrentHashMap.newKeySet();
    private final Set<WebSocketSession> writing = ConcurrentHashMap.newKeySet();
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore querySlots = new Semaphore(4);

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws IOException {
        URI uri = session.getUri();
        String query = uri == null ? null : uri.getRawQuery();
        if (query == null) {
            subscriptions.put(session, OVERVIEW);
            return;
        }
        if (query.matches("deviceId=[1-9][0-9]{0,18}")) {
            try {
                long deviceId = Long.parseLong(query.substring("deviceId=".length()));
                subscriptions.put(session, deviceId);
                return;
            } catch (NumberFormatException exception) {
                log.debug("订阅设备编号超出范围", exception);
            }
        }
        session.close(CloseStatus.POLICY_VIOLATION);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
        // 只读通道不接收命令，也不根据客户端消息触发采集。
        disconnect(session, CloseStatus.POLICY_VIOLATION);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        subscriptions.remove(session);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.debug("实时连接传输异常，连接编号 {}", session.getId(), exception);
        disconnect(session, CloseStatus.SERVER_ERROR);
    }

    /** 即使没有新样本也重算新鲜度，完整快照同时作为浏览器检测半开连接的心跳。 */
    @Scheduled(fixedDelay = 1000)
    public void publish() {
        Map<Long, List<WebSocketSession>> groups = subscriptions.entrySet().stream().collect(
                Collectors.groupingBy(Map.Entry::getValue, Collectors.mapping(Map.Entry::getKey, Collectors.toList())));
        groups.forEach((deviceId, sessions) -> {
            if (pending.add(deviceId)) {
                workers.execute(() -> broadcast(deviceId, sessions));
            }
        });
    }

    private void broadcast(long deviceId, List<WebSocketSession> sessions) {
        try {
            querySlots.acquire();
            String json;
            try {
                if (sessions.stream().noneMatch(subscriptions::containsKey)) {
                    return;
                }
                json = mapper.writeValueAsString(snapshot(deviceId));
            } catch (ResponseStatusException exception) {
                String reason = exception.getStatusCode().value() == 404 ? "设备不存在" : "实时数据暂不可用";
                json = mapper.writeValueAsString(Map.of("type", "error", "message", reason));
            } catch (RuntimeException exception) {
                log.warn("查询实时快照失败，订阅编号 {}", deviceId, exception);
                json = mapper.writeValueAsString(Map.of("type", "error", "message", "实时数据暂不可用"));
            } finally {
                querySlots.release();
            }
            TextMessage message = new TextMessage(json);
            for (WebSocketSession session : sessions) {
                // 慢客户端跳过本帧，下轮直接发送最新完整快照，避免排队和并发写同一连接。
                if (writing.add(session)) {
                    workers.execute(() -> send(session, message));
                }
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } finally {
            pending.remove(deviceId);
        }
    }

    private Map<String, Object> snapshot(long deviceId) {
        if (deviceId == OVERVIEW) {
            List<IotDevice> all = devices.listDevices();
            return Map.of("type", "overview", "devices", all.stream().map(IotDeviceVO::from).toList());
        }
        DeviceSnapshot snapshot = queries.snapshot(deviceId);
        return Map.of("type", "device", "device", IotDeviceVO.from(snapshot.device()), "points",
                snapshot.configured().stream().map(IotPointVO::from).toList(), "latest",
                snapshot.readings().stream().map(PointLatestVO::from).toList());
    }

    private void send(WebSocketSession session, TextMessage message) {
        try {
            if (subscriptions.containsKey(session) && session.isOpen()) {
                session.sendMessage(message);
            }
        } catch (IOException | RuntimeException exception) {
            log.debug("实时快照发送失败，连接编号 {}", session.getId(), exception);
            disconnect(session, CloseStatus.SERVER_ERROR);
        } finally {
            writing.remove(session);
        }
    }

    private void disconnect(WebSocketSession session, CloseStatus status) {
        subscriptions.remove(session);
        try {
            session.close(status);
        } catch (IOException exception) {
            log.debug("关闭实时连接失败，连接编号 {}", session.getId(), exception);
        }
    }

    @PreDestroy
    public void stop() {
        subscriptions.keySet().forEach(session -> disconnect(session, CloseStatus.GOING_AWAY));
        workers.shutdownNow();
    }
}
