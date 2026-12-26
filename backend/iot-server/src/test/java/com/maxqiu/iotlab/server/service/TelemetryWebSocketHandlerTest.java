package com.maxqiu.iotlab.server.service;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.entity.IotPoint;
import com.maxqiu.iotlab.server.telemetry.LatestPointValue;
import com.maxqiu.iotlab.server.telemetry.PointHistoryStore;
import com.maxqiu.iotlab.server.telemetry.PointSample;
import com.maxqiu.iotlab.server.telemetry.RedisLatestValueStore;
import com.maxqiu.iotlab.server.websocket.TelemetryWebSocketHandler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TelemetryWebSocketHandlerTest {
    private final IotDeviceService devices = mock(IotDeviceService.class);
    private final IotPointService points = mock(IotPointService.class);
    private final IotCollectTaskService tasks = mock(IotCollectTaskService.class);
    private final RedisLatestValueStore latest = mock(RedisLatestValueStore.class);
    private final TelemetryQueryService queries = new TelemetryQueryService(devices, points, tasks, latest,
            mock(PointHistoryStore.class));
    private final ObjectMapper mapper = new ObjectMapper();
    private final TelemetryWebSocketHandler handler = new TelemetryWebSocketHandler(devices, queries, mapper);

    @AfterEach
    void stop() {
        handler.stop();
    }

    @Test
    void sharesQueriesByDeviceAndSeparatesOverview() throws Exception {
        BlockingQueue<JsonNode> overview = new LinkedBlockingQueue<>();
        BlockingQueue<JsonNode> first = new LinkedBlockingQueue<>();
        BlockingQueue<JsonNode> second = new LinkedBlockingQueue<>();
        subscribe("", overview);
        subscribe("?deviceId=1", first);
        subscribe("?deviceId=1", second);
        prepareDevice();
        handler.publish();

        JsonNode list = overview.poll(3, TimeUnit.SECONDS);
        assertThat(list.path("type").asString()).isEqualTo("overview");
        assertThat(list.at("/devices/0/id").asLong()).isEqualTo(1L);
        JsonNode frame = first.poll(3, TimeUnit.SECONDS);
        assertThat(frame).isEqualTo(second.poll(3, TimeUnit.SECONDS));
        assertThat(frame.path("type").asString()).isEqualTo("device");
        assertThat(frame.at("/device/id").asLong()).isEqualTo(1L);
        assertThat(frame.at("/points/0/id").asLong()).isEqualTo(101L);
        assertThat(frame.at("/latest/0/pointId").asLong()).isEqualTo(101L);
        assertThat(frame.at("/latest/0/value").isNull()).isTrue();
        verify(devices).requireDevice(1L);
        verify(devices).listDevices();
    }

    @Test
    void reportsUnavailableDataWithoutExposingInternalErrors() throws Exception {
        BlockingQueue<JsonNode> frames = new LinkedBlockingQueue<>();
        subscribe("?deviceId=1", frames);
        prepareDevice();
        when(latest.read(1L, List.of(101L))).thenThrow(new RedisConnectionFailureException("内部错误"));
        handler.publish();
        JsonNode error = frames.poll(3, TimeUnit.SECONDS);
        assertThat(error.path("type").asString()).isEqualTo("error");
        assertThat(error.path("message").asString()).isEqualTo("实时数据暂不可用");
        assertThat(error.has("latest")).isFalse();
    }

    @Test
    void recalculatesFreshnessAndRecoversWithoutResubscribing() throws Exception {
        BlockingQueue<JsonNode> frames = new LinkedBlockingQueue<>();
        subscribe("?deviceId=1", frames);
        prepareDevice();
        // 用受控时间戳覆盖过期边界，无需等待采集周期。
        long nowMs = System.currentTimeMillis();
        LatestPointValue fresh = new LatestPointValue(BigDecimal.ZERO, null, nowMs, nowMs, PointSample.Quality.GOOD,
                null, null);
        long oldMs = nowMs - 60000;
        LatestPointValue expired = new LatestPointValue(BigDecimal.ZERO, null, oldMs, oldMs, PointSample.Quality.GOOD,
                null, null);
        when(latest.read(1L, List.of(101L))).thenReturn(Map.of(101L, fresh));
        JsonNode first = nextFrame(frames);
        assertThat(first.at("/latest/0/quality").asString()).isEqualTo("GOOD");
        assertThat(first.at("/latest/0/value").isNumber()).isTrue();
        assertThat(first.at("/latest/0/value").asInt()).isZero();
        when(latest.read(1L, List.of(101L))).thenReturn(Map.of(101L, expired));
        JsonNode stale = nextFrame(frames);
        assertThat(stale.at("/latest/0/quality").asString()).isEqualTo("STALE");
        assertThat(stale.at("/latest/0/lastQuality").asString()).isEqualTo("GOOD");
        when(latest.read(1L, List.of(101L))).thenReturn(Map.of(101L, fresh));
        assertThat(nextFrame(frames).at("/latest/0/quality").asString()).isEqualTo("GOOD");
    }

    private JsonNode nextFrame(BlockingQueue<JsonNode> frames) throws InterruptedException {
        // 上一帧已进入测试队列时，发送线程可能尚未释放写入标记。
        for (int attempt = 0; attempt < 10; attempt++) {
            handler.publish();
            JsonNode frame = frames.poll(200, TimeUnit.MILLISECONDS);
            if (frame != null) {
                return frame;
            }
        }
        throw new AssertionError("未收到实时快照");
    }

    @Test
    void doesNotQueryForClosedConnectionsOrAcceptCommands() throws Exception {
        WebSocketSession closed = subscribe("", new LinkedBlockingQueue<>());
        handler.afterConnectionClosed(closed, CloseStatus.NORMAL);
        WebSocketSession client = subscribe("?deviceId=5", new LinkedBlockingQueue<>());
        handler.handleMessage(client, new TextMessage("采集"));
        verify(client).close(CloseStatus.POLICY_VIOLATION);
        for (String query : List.of("?deviceId=0", "?deviceId=1&deviceId=2", "?deviceId=9999999999999999999",
                "?id=7")) {
            WebSocketSession invalid = subscribe(query, new LinkedBlockingQueue<>());
            verify(invalid).close(CloseStatus.POLICY_VIOLATION);
        }
        handler.publish();
        verifyNoInteractions(points, devices, latest);
    }

    private WebSocketSession subscribe(String query, BlockingQueue<JsonNode> messages) throws IOException {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getUri()).thenReturn(URI.create("ws://localhost/ws/telemetry" + query));
        when(session.isOpen()).thenReturn(true);
        doAnswer(invocation -> {
            TextMessage message = invocation.getArgument(0);
            messages.add(mapper.readTree(message.getPayload()));
            return null;
        }).when(session).sendMessage(any(TextMessage.class));
        handler.afterConnectionEstablished(session);
        return session;
    }

    private void prepareDevice() {
        IotDevice device = new IotDevice();
        device.setId(1L);
        device.setEnabled((byte) 1);
        IotPoint point = new IotPoint();
        point.setDeviceId(1L);
        point.setId(101L);
        point.setCollectTaskId(10L);
        point.setEnabled((byte) 1);
        IotCollectTask task = new IotCollectTask();
        task.setId(10L);
        task.setIntervalMs(2000);
        when(devices.listDevices()).thenReturn(List.of(device));
        when(devices.requireDevice(1L)).thenReturn(device);
        when(points.listByDeviceId(1L)).thenReturn(List.of(point));
        when(tasks.listEnabledForDevice(1L)).thenReturn(List.of(task));
    }
}
