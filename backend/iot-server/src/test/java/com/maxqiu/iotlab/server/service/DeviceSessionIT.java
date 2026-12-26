package com.maxqiu.iotlab.server.service;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.UUID;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestConstructor;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import org.junit.jupiter.api.Test;

import com.maxqiu.iotlab.protocol.ProtocolClient;
import com.maxqiu.iotlab.server.dto.DeviceRequest;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.service.DeviceSessionManager.Mode;

import lombok.RequiredArgsConstructor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 仅用于开发库。需要真实提交事务以验证提交后关闭连接，使用独立设备并在结束时清理。 */
@SpringBootTest(properties = "iot.collection.enabled=false")
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@RequiredArgsConstructor
class DeviceSessionIT {
    private final IotDeviceService devices;
    private final ConfigurationDeletionService deletion;
    private final DeviceSessionManager sessions;
    private final TransactionTemplate transactions;

    @Test
    void closesLiveSocketOnlyAfterCommittedConnectionChangeOrDeletion() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(3000);
            String code = "SESSION_IT_" + UUID.randomUUID();
            int port = server.getLocalPort();
            DeviceRequest original = new DeviceRequest(code, "测试电表", "METER", "127.0.0.1", port, 1, (byte) 1);
            DeviceRequest renamed = new DeviceRequest(code, "新名称", "METER", "127.0.0.1", port, 1, (byte) 1);
            DeviceRequest disabled = new DeviceRequest(code, "新名称", "METER", "127.0.0.1", port, 1, (byte) 0);
            DeviceRequest changed = new DeviceRequest(code, "新名称", "METER", "127.0.0.1", port, 2, (byte) 1);
            IotDevice device = devices.saveDevice(null, original);
            long deviceId = device.getId();
            try {
                try (Socket socket = connect(server, deviceId)) {
                    devices.saveDevice(deviceId, renamed);
                    transactions.executeWithoutResult((TransactionStatus transaction) -> {
                        devices.saveDevice(deviceId, disabled);
                        transaction.setRollbackOnly();
                    });
                    // 改名和回滚均应保留原连接。对端没有请求，也不应收到 EOF。
                    socket.setSoTimeout(250);
                    assertThrows(SocketTimeoutException.class, () -> socket.getInputStream().read());
                    socket.setSoTimeout(3000);
                    devices.saveDevice(deviceId, changed);
                    assertEquals(-1, socket.getInputStream().read());
                }
                try (Socket socket = connect(server, deviceId)) {
                    devices.saveDevice(deviceId,
                            new DeviceRequest(code, "新名称", "METER", "127.0.0.1", port, 2, (byte) 0));
                    assertEquals(-1, socket.getInputStream().read());
                }
                devices.saveDevice(deviceId, original);
                try (Socket socket = connect(server, deviceId)) {
                    deletion.deleteDevice(deviceId);
                    assertEquals(-1, socket.getInputStream().read());
                }
            } finally {
                if (devices.getById(deviceId) != null) {
                    deletion.deleteDevice(deviceId);
                }
            }
        }
    }

    private Socket connect(ServerSocket server, long deviceId) throws Exception {
        assertTrue(sessions.execute(deviceId, 2000, Mode.TASK, ProtocolClient::isConnected));
        Socket socket = server.accept();
        socket.setSoTimeout(3000);
        return socket;
    }
}
