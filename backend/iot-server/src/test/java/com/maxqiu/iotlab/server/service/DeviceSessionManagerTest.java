package com.maxqiu.iotlab.server.service;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.maxqiu.iotlab.protocol.ProtocolClient;
import com.maxqiu.iotlab.protocol.ProtocolClientFactory;
import com.maxqiu.iotlab.protocol.ProtocolException;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.service.DeviceSessionManager.Mode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DeviceSessionManagerTest {
    private final IotDeviceService devices = mock(IotDeviceService.class);
    private final ProtocolClientFactory factory = mock(ProtocolClientFactory.class);
    private final DeviceSessionManager sessions = new DeviceSessionManager(devices, factory);
    private final ProtocolClient first = connectedClient();
    private final ProtocolClient second = connectedClient();
    private final IotDevice meter = device(1L, 1502);

    @BeforeEach
    void prepare() throws ProtocolException {
        when(devices.requireDevice(1L)).thenReturn(meter);
        when(factory.open("127.0.0.1", 1502, 1, 2000)).thenReturn(first, second);
    }

    @AfterEach
    void close() {
        sessions.close();
    }

    @Test
    void pointAndTaskShareClientButHandshakeUsesTemporaryConnection() throws ProtocolException {
        assertTrue(read(1L));
        meter.setDeviceName("改名后的电表");
        sessions.execute(1L, 2000, Mode.POINT, (ProtocolClient client) -> {
            assertSame(first, client);
            return true;
        });
        sessions.execute(1L, 2000, Mode.PROBE, (ProtocolClient client) -> {
            assertSame(second, client);
            return true;
        });
        verify(second).close();
        assertTrue(read(1L));
        verify(first, never()).close();
        verify(factory, times(2)).open("127.0.0.1", 1502, 1, 2000);
    }

    @Test
    void replacesClientOnEndpointAndTimeoutChanges() throws ProtocolException {
        ProtocolClient third = connectedClient();
        when(factory.open("127.0.0.1", 1502, 2, 2000)).thenReturn(second);
        when(factory.open("127.0.0.1", 1502, 2, 500)).thenReturn(third);
        read(1L);
        meter.setUnitId(2);
        read(1L);
        verify(first).close();
        sessions.execute(1L, 500, Mode.TASK, ProtocolClient::isConnected);
        verify(second).close();
        verify(third).isConnected();
    }

    @Test
    void dropsDisabledDeviceAndOnlyAllowsTemporaryDiagnosticReads() throws ProtocolException {
        read(1L);
        meter.setEnabled((byte) 0);
        ResponseStatusException disabled = assertThrows(ResponseStatusException.class, () -> read(1L));
        assertEquals(HttpStatus.CONFLICT, disabled.getStatusCode());
        verify(first).close();
        sessions.execute(1L, 2000, Mode.POINT, ProtocolClient::isConnected);
        verify(second).close();
    }

    @Test
    void releasesPreviousConnectionWhenDatabaseRowDisappears() throws ProtocolException {
        read(1L);
        ResponseStatusException missing = new ResponseStatusException(HttpStatus.NOT_FOUND, "设备不存在");
        when(devices.requireDevice(1L)).thenThrow(missing);
        assertSame(missing, assertThrows(ResponseStatusException.class, () -> read(1L)));
        verify(first).close();
    }

    @Test
    void replacesDisconnectedClientBeforeNextRead() throws ProtocolException {
        read(1L);
        when(first.isConnected()).thenReturn(false);
        assertTrue(read(1L));
        verify(first).close();
        verify(second).isConnected();
    }

    @Test
    void retriesOpeningOnNextRoundAfterFailedConnect() throws ProtocolException {
        ProtocolException failure = new ProtocolException(ProtocolException.Kind.CONNECTION, "连接失败", null);
        when(factory.open("127.0.0.1", 1502, 1, 2000)).thenThrow(failure).thenReturn(second);
        assertSame(failure, assertThrows(ProtocolException.class, () -> read(1L)));
        assertTrue(read(1L));
        verify(second).isConnected();
    }

    @ParameterizedTest
    @EnumSource(ProtocolException.Kind.class)
    void onlyDeviceExceptionResponseKeepsConnection(ProtocolException.Kind kind) throws ProtocolException {
        ProtocolException failure = new ProtocolException(kind, "模拟采集异常", null);
        assertSame(failure, assertThrows(ProtocolException.class,
                () -> sessions.execute(1L, 2000, Mode.TASK, (ProtocolClient client) -> {
                    throw failure;
                })));
        assertTrue(read(1L));
        boolean keep = kind == ProtocolException.Kind.DEVICE_RESPONSE;
        verify(first, times(keep ? 0 : 1)).close();
        verify(factory, times(keep ? 1 : 2)).open("127.0.0.1", 1502, 1, 2000);
    }

    @Test
    void serializesSameDeviceWhileOtherDeviceContinues() throws Exception {
        when(devices.requireDevice(2L)).thenReturn(device(2L, 1503));
        when(factory.open("127.0.0.1", 1503, 1, 2000)).thenReturn(second);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Boolean> slow = executor
                    .submit(() -> sessions.execute(1L, 2000, Mode.TASK, (ProtocolClient client) -> {
                        started.countDown();
                        try {
                            return finish.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            throw new AssertionError(exception);
                        }
                    }));
            assertTrue(started.await(2, TimeUnit.SECONDS));
            Future<Boolean> queued = executor.submit(() -> read(1L));
            Future<Boolean> command = executor.submit(() -> sessions.executeCommand(1L, () -> true));
            Future<Boolean> other = executor.submit(() -> read(2L));
            try {
                assertTrue(other.get(2, TimeUnit.SECONDS));
                assertThrows(TimeoutException.class, () -> queued.get(150, TimeUnit.MILLISECONDS));
                assertThrows(TimeoutException.class, () -> command.get(150, TimeUnit.MILLISECONDS));
            } finally {
                finish.countDown();
            }
            assertTrue(slow.get(2, TimeUnit.SECONDS));
            assertTrue(queued.get(2, TimeUnit.SECONDS));
            assertTrue(command.get(2, TimeUnit.SECONDS));
            verify(factory).open("127.0.0.1", 1502, 1, 2000);
        }
    }

    @Test
    void shutdownClosesEveryDeviceOnceAndRejectsNewOperations() throws ProtocolException {
        when(devices.requireDevice(2L)).thenReturn(device(2L, 1503));
        when(factory.open("127.0.0.1", 1503, 1, 2000)).thenReturn(second);
        read(1L);
        read(2L);
        sessions.close();
        sessions.close();
        verify(first).close();
        verify(second).close();
        ResponseStatusException stopped = assertThrows(ResponseStatusException.class, () -> read(1L));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, stopped.getStatusCode());
    }

    private boolean read(long deviceId) throws ProtocolException {
        return sessions.execute(deviceId, 2000, Mode.TASK, ProtocolClient::isConnected);
    }

    private static ProtocolClient connectedClient() {
        ProtocolClient client = mock(ProtocolClient.class);
        when(client.isConnected()).thenReturn(true);
        return client;
    }

    private static IotDevice device(long deviceId, int port) {
        IotDevice device = new IotDevice();
        device.setId(deviceId);
        device.setHost("127.0.0.1");
        device.setPort(port);
        device.setUnitId(1);
        device.setEnabled((byte) 1);
        return device;
    }
}
