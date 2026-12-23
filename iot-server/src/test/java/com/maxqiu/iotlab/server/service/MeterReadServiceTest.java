package com.maxqiu.iotlab.server.service;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.springframework.http.HttpStatus;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.server.ResponseStatusException;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.maxqiu.iotlab.protocol.BatchReadPlanner.ReadBlock;
import com.maxqiu.iotlab.protocol.ModbusReader;
import com.maxqiu.iotlab.protocol.ProtocolClient;
import com.maxqiu.iotlab.protocol.ProtocolClientFactory;
import com.maxqiu.iotlab.protocol.ProtocolException;
import com.maxqiu.iotlab.server.config.CollectionConfiguration;
import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.entity.IotPoint;
import com.maxqiu.iotlab.server.properties.CollectionProperties;
import com.maxqiu.iotlab.server.telemetry.PointSample;
import com.maxqiu.iotlab.server.telemetry.PointSample.FailureType;
import com.maxqiu.iotlab.server.telemetry.PointSample.Quality;
import com.maxqiu.iotlab.server.vo.ReadingVO;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** 用可替换的客户端验证连接生命周期，再用本机 TCP 连接核对真实报文。 */
class MeterReadServiceTest {
    private static final HexFormat HEX = HexFormat.ofDelimiter(" ");
    private final IotDeviceService devices = mock(IotDeviceService.class);
    private final IotCollectTaskService tasks = mock(IotCollectTaskService.class);
    private final IotPointService points = mock(IotPointService.class);
    private final ProtocolClientFactory factory = mock(ProtocolClientFactory.class);
    private final ProtocolClient client = mock(ProtocolClient.class);
    private final DeviceSessionManager sessions = new DeviceSessionManager(devices, factory);
    private final MeterReadService service = new MeterReadService(tasks, points, sessions);

    @AfterEach
    void closeSessions() {
        sessions.close();
    }

    @Test
    void connectionTestOnlyOpensAndClosesClient() throws ProtocolException {
        configureMeter(1502);
        when(factory.open("127.0.0.1", 1502, 1, 2000)).thenReturn(client);

        assertTrue(service.testConnection(1L).connected());
        verify(devices, never()).recordRead(any(), any());
        verify(client).close();
        verifyNoMoreInteractions(client);
    }

    @Test
    void singlePointUsesDefaultTimeoutAndClosesAfterDecodeFailure() throws ProtocolException {
        configureMeter(1502);
        IotPoint voltage = point(101, "VOLTAGE", 3, 0, "0.1", "V");
        voltage.setDeviceId(1L);
        when(points.requirePoint(101L)).thenReturn(voltage);
        when(factory.open("127.0.0.1", 1502, 1, 2000)).thenReturn(client);
        when(client.read(PointRules.readSpec(voltage))).thenReturn(new byte[]{0});

        ResponseStatusException failure = assertThrows(ResponseStatusException.class, () -> service.readPoint(101L));
        assertEquals(HttpStatus.BAD_GATEWAY, failure.getStatusCode());
        verify(client).close();
    }

    @Test
    void taskUsesConfiguredTimeoutAndKeepsReadFailureWhenCloseAlsoFails() throws ProtocolException {
        configureMeter(1502);
        ProtocolException timeout = new ProtocolException(ProtocolException.Kind.TIMEOUT, "读取超时", null);
        ProtocolException closeFailure = new ProtocolException(ProtocolException.Kind.COMMUNICATION, "关闭失败", null);
        when(factory.open("127.0.0.1", 1502, 1, 3000)).thenReturn(client);
        when(client.read(any(ReadBlock.class))).thenThrow(timeout);
        doThrow(closeFailure).when(client).close();

        ProtocolException failure = assertThrows(ProtocolException.class, () -> service.execute(10L));
        assertSame(timeout, failure);
        assertArrayEquals(new Throwable[]{closeFailure}, failure.getSuppressed());
        verify(client).read(any(ReadBlock.class));
        verify(client).close();
    }

    @Test
    void rejectsInvalidDatabaseSettingsBeforeOpeningClient() {
        configureMeter(0);
        ResponseStatusException failure = assertThrows(ResponseStatusException.class, () -> service.execute(10L));
        assertEquals(HttpStatus.CONFLICT, failure.getStatusCode());
        verifyNoInteractions(factory);
    }

    @Test
    void isolatesInvalidConfigurationAndDecodingWithinOneRound() throws ProtocolException {
        configureMeter(1502);
        IotPoint invalid = point(100, "INVALID", 3, -1, "1", null);
        IotPoint voltage = point(101, "VOLTAGE", 3, 0, "0.1", "V");
        IotPoint temperature = point(102, "TEMP", 3, 1, "1", "℃");
        temperature.setDataType("FLOAT32");
        IotPoint contact = new IotPoint();
        contact.setId(103L);
        contact.setFunctionCode(1);
        contact.setRegisterAddress(2);
        contact.setDataType("BOOL");
        when(points.listEnabledForTask(1L, 10L)).thenReturn(List.of(invalid, voltage, temperature, contact));
        when(factory.open("127.0.0.1", 1502, 1, 3000)).thenReturn(client);
        // FC01 先返回关闭状态，FC03 合并块里同时包含正常电压与 NaN。
        when(client.read(any(ReadBlock.class))).thenReturn(new byte[]{0}, HEX.parseHex("08 9d 7f c0 00 00"));
        CollectionAttempt attempt = service.collect(10L);
        assertNull(attempt.failure());
        List<PointSample> samples = attempt.samples();
        assertEquals(List.of(100L, 101L, 102L, 103L), samples.stream().map(PointSample::pointId).toList());
        assertEquals(4, samples.stream().map(PointSample::sampleId).distinct().count());
        assertThrows(UnsupportedOperationException.class, samples::clear);
        for (PointSample sample : samples) {
            assertEquals(1L, sample.deviceId());
            assertEquals(0, sample.collectedAt().getNano() % 1_000_000);
        }
        assertEquals(FailureType.CONFIGURATION, samples.getFirst().failureType());
        assertEquals(Quality.GOOD, samples.get(1).quality());
        assertEquals(new BigDecimal("220.5"), samples.get(1).value());
        assertEquals("08 9D", samples.get(1).raw());
        assertEquals(samples.get(1).collectedAt(), samples.get(2).collectedAt());
        assertEquals(Quality.BAD, samples.get(2).quality());
        assertEquals(FailureType.DECODE, samples.get(2).failureType());
        assertNull(samples.get(2).value());
        assertEquals("7F C0 00 00", samples.get(2).raw());
        assertTrue(samples.get(2).failureReason().contains("NaN"));
        assertEquals(false, samples.getLast().value());
        assertEquals("00", samples.getLast().raw());
        DeviceReadState state = recordedState();
        assertNull(state.getLastError());
        assertEquals(samples.get(1).collectedAt(), state.getLastSuccessAt().toInstant(ZoneOffset.UTC));
        verify(client, never()).close();
    }

    @Test
    void configurationAloneDoesNotChangeCommunicationState() {
        configureMeter(1502);
        when(points.listEnabledForTask(1L, 10L)).thenReturn(List.of(point(101, "INVALID", 3, -1, "1", null)));
        CollectionAttempt attempt = service.collect(10L);
        assertEquals(FailureType.CONFIGURATION, attempt.samples().getFirst().failureType());
        verify(devices, never()).recordRead(any(), any());
        verifyNoInteractions(factory);
    }

    @Test
    void exceptionResponseAndDecodeFailureProveReachabilityWithoutGoodData() throws ProtocolException {
        configureMeter(1502);
        IotPoint temperature = point(103, "TEMP", 4, 0, "1", "℃");
        temperature.setDataType("FLOAT32");
        when(points.listEnabledForTask(1L, 10L)).thenReturn(List.of(
                point(101, "VOLTAGE", 3, 0, "0.1", "V"), temperature));
        when(factory.open("127.0.0.1", 1502, 1, 3000)).thenReturn(client);
        ProtocolException illegalAddress = new ProtocolException(ProtocolException.Kind.DEVICE_RESPONSE, "0x02", null);
        when(client.read(any(ReadBlock.class))).thenThrow(illegalAddress).thenReturn(HEX.parseHex("7f c0 00 00"));
        CollectionAttempt attempt = service.collect(10L);
        assertEquals(FailureType.DEVICE_RESPONSE, attempt.samples().getFirst().failureType());
        assertEquals(FailureType.DECODE, attempt.samples().getLast().failureType());
        DeviceReadState state = recordedState();
        assertEquals(attempt.samples().getLast().collectedAt(), state.getLastSeenAt().toInstant(ZoneOffset.UTC));
        assertNull(state.getLastSuccessAt());
        assertNull(state.getLastError());
    }

    @Test
    void statusWriteFailureDoesNotChangeSamplesOrProtocolError() throws ProtocolException {
        configureMeter(1502);
        when(factory.open("127.0.0.1", 1502, 1, 3000)).thenReturn(client);
        ProtocolException timeout = new ProtocolException(ProtocolException.Kind.TIMEOUT, "超时", null);
        when(client.read(any(ReadBlock.class))).thenReturn(HEX.parseHex("08 9d 02 0b")).thenThrow(timeout);
        doThrow(new IllegalStateException("模拟状态写入失败")).when(devices).recordRead(any(), any());
        CollectionAttempt attempt = service.collect(10L);
        assertSame(timeout, attempt.failure());
        assertEquals(Quality.GOOD, attempt.samples().getFirst().quality());
        assertEquals(FailureType.TIMEOUT, attempt.samples().get(1).failureType());
        verify(client, times(2)).read(any(ReadBlock.class));
    }

    private DeviceReadState recordedState() {
        ArgumentCaptor<DeviceReadState> state = ArgumentCaptor.forClass(DeviceReadState.class);
        verify(devices).recordRead(any(IotDevice.class), state.capture());
        return state.getValue();
    }

    @Test
    void boundsErrorTextWithoutSplittingSupplementaryCharacters() throws ProtocolException {
        configureMeter(1502);
        String detail = "故障𠀀".repeat(300);
        ProtocolException failure = new ProtocolException(ProtocolException.Kind.COMMUNICATION, detail, null);
        when(factory.open("127.0.0.1", 1502, 1, 3000)).thenThrow(failure);
        CollectionAttempt attempt = service.collect(10L);
        assertSame(failure, attempt.failure());
        String error = recordedState().getLastError();
        assertEquals(512, error.codePointCount(0, error.length()));
        assertTrue(("COMMUNICATION " + detail).startsWith(error));
        assertFalse(Character.isHighSurrogate(error.charAt(error.length() - 1)));
    }

    @Test
    void illegalAddressAffectsOnlyTheRejectedBlock() throws ProtocolException {
        configureMeter(1502);
        when(factory.open("127.0.0.1", 1502, 1, 3000)).thenReturn(client);
        ProtocolException illegalAddress = new ProtocolException(ProtocolException.Kind.DEVICE_RESPONSE, "0x02", null);
        when(client.read(any(ReadBlock.class))).thenThrow(illegalAddress).thenReturn(HEX.parseHex("00 19"));
        CollectionAttempt attempt = service.collect(10L);
        assertNull(attempt.failure());
        List<PointSample> samples = attempt.samples();
        assertEquals(FailureType.DEVICE_RESPONSE, samples.getFirst().failureType());
        assertEquals("0x02", samples.getLast().failureReason());
        assertEquals(new BigDecimal("25"), samples.get(1).value());
        verify(client, never()).close();
    }

    @Test
    void failedConnectionMarksAllSelectedPointsBad() throws ProtocolException {
        configureMeter(1502);
        ProtocolException failure = new ProtocolException(ProtocolException.Kind.CONNECTION, "连接失败", null);
        when(factory.open("127.0.0.1", 1502, 1, 3000)).thenThrow(failure);
        CollectionAttempt attempt = service.collect(10L);
        assertSame(failure, attempt.failure());
        assertEquals(3, attempt.samples().size());
        DeviceReadState state = recordedState();
        assertNull(state.getLastSeenAt());
        assertNull(state.getLastSuccessAt());
        assertTrue(state.getLastError().startsWith("CONNECTION"));
        for (PointSample sample : attempt.samples()) {
            assertEquals(Quality.BAD, sample.quality());
            assertEquals(FailureType.CONNECTION, sample.failureType());
            assertNull(sample.raw());
            assertNull(sample.value());
        }
    }

    @Test
    void truncatedResponseDistinguishesUnreadPointsAfterReordering() throws ProtocolException {
        configureMeter(1502);
        when(points.listEnabledForTask(1L, 10L)).thenReturn(List.of(
                point(103, "TEMP", 4, 0, "1", "℃"), point(102, "CURRENT", 3, 1, "0.01", "A")));
        when(factory.open("127.0.0.1", 1502, 1, 3000)).thenReturn(client);
        when(client.read(any(ReadBlock.class))).thenReturn(new byte[]{1});
        CollectionAttempt attempt = service.collect(10L);
        assertEquals(ProtocolException.Kind.INVALID_RESPONSE, attempt.failure().getKind());
        assertEquals(FailureType.NOT_READ, attempt.samples().getFirst().failureType());
        assertEquals(FailureType.INVALID_RESPONSE, attempt.samples().getLast().failureType());
        DeviceReadState state = recordedState();
        assertNull(state.getLastSeenAt());
        assertTrue(state.getLastError().startsWith("INVALID_RESPONSE"));
        assertNull(attempt.samples().getLast().raw());
        verify(client).close();
    }

    @Test
    void terminalTimeoutKeepsValidSamplesFromEarlierBlocks() throws ProtocolException {
        configureMeter(1502);
        when(factory.open("127.0.0.1", 1502, 1, 3000)).thenReturn(client);
        ProtocolException timeout = new ProtocolException(ProtocolException.Kind.TIMEOUT, "读取超时", null);
        when(client.read(any(ReadBlock.class))).thenReturn(HEX.parseHex("08 9d 02 0b")).thenThrow(timeout);
        CollectionAttempt attempt = service.collect(10L);
        assertSame(timeout, attempt.failure());
        assertEquals(new BigDecimal("220.5"), attempt.samples().getFirst().value());
        assertEquals(FailureType.TIMEOUT, attempt.samples().get(1).failureType());
        assertEquals(new BigDecimal("5.23"), attempt.samples().getLast().value());
        DeviceReadState state = recordedState();
        assertTrue(state.getLastError().startsWith("TIMEOUT"));
        assertEquals(attempt.samples().getFirst().collectedAt(), state.getLastSuccessAt().toInstant(ZoneOffset.UTC));
        assertEquals(state.getLastSeenAt(), state.getLastSuccessAt());
        verify(client).close();
    }

    @Test
    void retriesWholeRoundOnNewSocketBeforeNextPeriod() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
             DeviceSessionManager manager = new DeviceSessionManager(devices, ModbusReader::new)) {
            server.setSoTimeout(6000);
            configureMeter(server.getLocalPort());
            IotCollectTask task = tasks.requireTask(10L);
            task.setId(10L);
            task.setIntervalMs(60000);
            task.setTimeoutMs(1000);
            task.setRetryCount(1);
            MeterReadService tcpService = new MeterReadService(tasks, points, manager);
            CompletableFuture<List<PointSample>> result = new CompletableFuture<>();
            CollectionProperties properties = new CollectionProperties();
            CollectionConfiguration configuration = new CollectionConfiguration();
            ThreadPoolTaskScheduler timer = spy(configuration.collectionTimer());
            ThreadPoolTaskExecutor workers = configuration.collectionWorkers(properties);
            CollectionScheduler scheduler = new CollectionScheduler(properties, tasks, tcpService, timer, workers,
                    result::complete);
            timer.initialize();
            workers.initialize();
            try {
                scheduler.reconcile(List.of(task));
                // 只提前触发一次正常周期，重试由真实定时器和工作池执行。
                ArgumentCaptor<Runnable> tick = ArgumentCaptor.forClass(Runnable.class);
                verify(timer).scheduleAtFixedRate(tick.capture(), any(Instant.class), any(Duration.class));
                tick.getValue().run();
                try (Socket broken = server.accept()) {
                    broken.setSoTimeout(3000);
                    exchange(broken, "03 00 00 00 02", "03 04 00 01 00 02");
                    assertEquals(12, broken.getInputStream().readNBytes(12).length);
                }
                try (Socket recovered = server.accept()) {
                    recovered.setSoTimeout(3000);
                    exchange(recovered, "03 00 00 00 02", "03 04 08 9D 02 0B");
                    exchange(recovered, "04 00 00 00 01", "04 02 00 19");
                    List<PointSample> readings = result.get(3, TimeUnit.SECONDS);
                    assertEquals(3, readings.size());
                    assertTrue(readings.stream().allMatch((PointSample sample) -> sample.quality() == PointSample.Quality.GOOD));
                    assertEquals(new BigDecimal("220.5"), readings.getFirst().value());
                    assertEquals(new BigDecimal("5.23"), readings.getLast().value());
                    ArgumentCaptor<DeviceReadState> states = ArgumentCaptor.forClass(DeviceReadState.class);
                    verify(devices, times(2)).recordRead(any(IotDevice.class), states.capture());
                    assertTrue(states.getAllValues().getFirst().getLastError().startsWith("COMMUNICATION"));
                    assertNull(states.getAllValues().getLast().getLastError());
                }
            } finally {
                scheduler.stop();
                timer.shutdown();
                workers.shutdown();
            }
        }
    }

    @Test
    void reconnectsOnNextRoundAfterPeerDropsRequest() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
             ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
             DeviceSessionManager manager = new DeviceSessionManager(devices, ModbusReader::new)) {
            server.setSoTimeout(6000);
            configureMeter(server.getLocalPort());
            Future<Void> simulator = executor.submit(() -> {
                // 收到完整请求后直接断开，下一条连接才恢复正常应答。
                try (Socket broken = server.accept()) {
                    broken.setSoTimeout(3000);
                    assertEquals(12, broken.getInputStream().readNBytes(12).length);
                }
                try (Socket recovered = server.accept()) {
                    recovered.setSoTimeout(3000);
                    exchange(recovered, "03 00 00 00 02", "03 04 08 9D 02 0B");
                    exchange(recovered, "04 00 00 00 01", "04 02 00 19");
                }
                return null;
            });
            MeterReadService tcpService = new MeterReadService(tasks, points, manager);
            assertThrows(ProtocolException.class, () -> tcpService.execute(10L));
            List<ReadingVO> results = tcpService.execute(10L);
            simulator.get();
            assertEquals(new BigDecimal("220.5"), results.getFirst().value());
            assertEquals(new BigDecimal("5.23"), results.getLast().value());
        }
    }

    @Test
    void reusesOneTcpConnectionAcrossTwoRoundsAndRestoresMixedFunctionOrder() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
             ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            server.setSoTimeout(5000);
            configureMeter(server.getLocalPort());
            Future<Void> simulator = executor.submit(() -> {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(5000);
                    for (int round = 0; round < 2; round++) {
                        exchange(socket, "03 00 00 00 02", "03 04 08 9D 02 0B");
                        exchange(socket, "04 00 00 00 01", "04 02 00 19");
                    }
                    assertEquals(-1, socket.getInputStream().read(), "管理器关闭时应释放 TCP 连接");
                }
                return null;
            });

            List<ReadingVO> results;
            try (DeviceSessionManager manager = new DeviceSessionManager(devices, ModbusReader::new)) {
                MeterReadService tcpService = new MeterReadService(tasks, points, manager);
                results = tcpService.execute(10L);
                assertEquals(results, tcpService.execute(10L));
            }
            simulator.get();
            assertEquals(List.of(
                    new ReadingVO(101, "VOLTAGE", 3, 0, "08 9D", new BigDecimal("220.5"), "V"),
                    new ReadingVO(103, "TEMP", 4, 0, "00 19", new BigDecimal("25"), "℃"),
                    new ReadingVO(102, "CURRENT", 3, 1, "02 0B", new BigDecimal("5.23"), "A")
            ), results);
        }
    }

    private void configureMeter(int port) {
        IotDevice device = new IotDevice();
        device.setId(1L);
        device.setHost("127.0.0.1");
        device.setPort(port);
        device.setUnitId(1);
        device.setEnabled((byte) 1);
        when(devices.requireDevice(1L)).thenReturn(device);

        IotCollectTask task = new IotCollectTask();
        task.setDeviceId(1L);
        task.setEnabled((byte) 1);
        task.setTimeoutMs(3000);
        when(tasks.requireTask(10L)).thenReturn(task);

        // 数据库按地址、ID 排序，两个相邻的 FC03 点位之间插入一个 FC04 点位。
        when(points.listEnabledForTask(1L, 10L)).thenReturn(List.of(
                point(101, "VOLTAGE", 3, 0, "0.1", "V"),
                point(103, "TEMP", 4, 0, "1", "℃"),
                point(102, "CURRENT", 3, 1, "0.01", "A")));
    }

    private static IotPoint point(long id, String code, int functionCode, int address, String scale, String unit) {
        IotPoint point = new IotPoint();
        point.setId(id);
        point.setPointCode(code);
        point.setFunctionCode(functionCode);
        point.setRegisterAddress(address);
        point.setDataType("UINT16");
        point.setByteOrder("ABCD");
        point.setScaleFactor(new BigDecimal(scale));
        point.setValueOffset(BigDecimal.ZERO);
        point.setUnit(unit);
        return point;
    }

    private static void exchange(Socket socket, String requestHex, String responseHex) throws IOException {
        DataInputStream input = new DataInputStream(socket.getInputStream());
        DataOutputStream output = new DataOutputStream(socket.getOutputStream());
        int transactionId = input.readUnsignedShort();
        assertEquals(0, input.readUnsignedShort());
        assertEquals(6, input.readUnsignedShort());
        assertEquals(1, input.readUnsignedByte());
        assertArrayEquals(HEX.parseHex(requestHex), input.readNBytes(5));
        byte[] response = HEX.parseHex(responseHex);
        output.writeShort(transactionId);
        output.writeShort(0);
        output.writeShort(1 + response.length);
        output.writeByte(1);
        output.write(response);
        output.flush();
    }

    @AfterAll
    static void close() {
        ModbusReader.releaseSharedResources();
    }
}
