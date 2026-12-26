package com.maxqiu.iotlab.server.service;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.server.ResponseStatusException;

import com.maxqiu.iotlab.protocol.ProtocolClient;
import com.maxqiu.iotlab.protocol.ProtocolClientFactory;
import com.maxqiu.iotlab.protocol.ProtocolException;
import com.maxqiu.iotlab.server.entity.IotDevice;

import jakarta.annotation.PreDestroy;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

/** 每台设备独占一个会话。锁覆盖一轮内的所有读取块，其他设备不等待这台设备的网络操作。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceSessionManager implements AutoCloseable {
    private final IotDeviceService devices;
    private final ProtocolClientFactory clientFactory;
    private final Map<Long, Session> sessions = new ConcurrentHashMap<>();
    private volatile boolean closed;

    enum Mode {
        PROBE, POINT, TASK, COMMAND
    }

    @FunctionalInterface
    interface Operation<T> {
        /** 客户端只在本次调用内有效，调用方不能保存或自行关闭它。 */
        T run(ProtocolClient client) throws ProtocolException;
    }

    @FunctionalInterface
    interface ReadOperation<T> {
        T run(ProtocolClient client, DeviceReadState state) throws ProtocolException;
    }

    <T> T execute(long deviceId, int timeoutMs, Mode mode, Operation<T> operation) throws ProtocolException {
        return execute(deviceId, timeoutMs, mode,
                (ProtocolClient client, DeviceReadState state) -> operation.run(client));
    }

    <T> T execute(long deviceId, int timeoutMs, Mode mode, ReadOperation<T> operation) throws ProtocolException {
        return withLock(deviceId, mode, (Session session) -> useSession(session, deviceId, timeoutMs, mode, operation));
    }

    @FunctionalInterface
    interface Command<T> {
        T run() throws ProtocolException;
    }

    /** 写操作与整轮采集互斥，但不创建或复用采集连接，也不触发采集重试。 */
    <T> T executeCommand(long deviceId, Command<T> command) throws ProtocolException {
        return withLock(deviceId, Mode.COMMAND, (Session session) -> command.run());
    }

    @FunctionalInterface
    private interface LockedOperation<T> {
        T run(Session session) throws ProtocolException;
    }

    private <T> T withLock(long deviceId, Mode mode, LockedOperation<T> operation) throws ProtocolException {
        while (true) {
            Session session = sessions.computeIfAbsent(deviceId, (Long id) -> new Session());
            synchronized (session) {
                // 等锁期间可能已释放旧会话，不能在已移除的对象上另建一条连接。
                if (sessions.get(deviceId) != session) {
                    continue;
                }
                long enteredNanos = System.nanoTime();
                try {
                    if (closed) {
                        throw new ResponseStatusException(SERVICE_UNAVAILABLE, "设备会话管理器已关闭");
                    }
                    return operation.run(session);
                } finally {
                    log.debug("会话占用,{},{},{},{}", deviceId, mode, enteredNanos, System.nanoTime());
                    if (session.client == null) {
                        sessions.remove(deviceId, session);
                    }
                }
            }
        }
    }

    private <T> T useSession(Session session, long deviceId, int timeoutMs, Mode mode, ReadOperation<T> operation)
            throws ProtocolException {
        // 获得设备锁后再读配置，避免排队的请求用旧地址重新建连。
        IotDevice device = currentDevice(deviceId, session);
        boolean enabled = device.getEnabled() != null && device.getEnabled() == 1;
        if (!enabled) {
            session.disconnect();
            if (mode == Mode.TASK) {
                throw new ResponseStatusException(CONFLICT, "设备或采集任务已停用");
            }
        }
        Endpoint endpoint = new Endpoint(device.getHost(), device.getPort(), device.getUnitId());
        if (session.client != null && (!endpoint.equals(session.endpoint) || !session.client.isConnected())) {
            session.disconnect();
        }
        // 连接测试必须验证新握手。停用设备仍允许诊断，但不为其保留长连接。
        if (mode == Mode.PROBE || !enabled) {
            try (ProtocolClient probe = clientFactory.open(endpoint.host(), endpoint.port(), endpoint.unitId(),
                    timeoutMs)) {
                return operation.run(probe, new DeviceReadState());
            }
        }
        // 驱动在建连时固定超时。临时握手不参与比较，避免关闭正在复用的采集连接。
        if (session.client != null && session.timeoutMs != timeoutMs) {
            session.disconnect();
        }
        DeviceReadState state = new DeviceReadState();
        try {
            if (session.client == null) {
                session.client = clientFactory.open(endpoint.host(), endpoint.port(), endpoint.unitId(), timeoutMs);
                session.endpoint = endpoint;
                session.timeoutMs = timeoutMs;
            }
            return operation.run(session.client, state);
        } catch (ProtocolException exception) {
            state.failed(exception, LocalDateTime.now());
            // 设备明确返回异常码仍是一帧有效响应。超时后则要隔离可能迟到的旧响应。
            if (exception.getKind() != ProtocolException.Kind.DEVICE_RESPONSE) {
                session.discard(exception);
            }
            throw exception;
        } catch (RuntimeException exception) {
            session.discard(exception);
            throw exception;
        } finally {
            // 在释放设备锁前按尝试顺序写一次。状态存储失败不能覆盖协议异常、丢弃样本或触发重读。
            if (state.getLastSeenAt() != null || state.getLastError() != null) {
                try {
                    devices.recordRead(device, state);
                } catch (RuntimeException exception) {
                    log.error("设备 {} 通信状态写入失败", deviceId, exception);
                }
            }
        }
    }

    private IotDevice currentDevice(long deviceId, Session session) throws ProtocolException {
        IotDevice device;
        try {
            device = devices.requireDevice(deviceId);
        } catch (ResponseStatusException exception) {
            // 设备也可能在应用外直接从数据库删除。
            if (exception.getStatusCode().equals(NOT_FOUND)) {
                session.discard(exception);
            }
            throw exception;
        }
        if (device.getHost() == null || device.getHost().isBlank() || device.getPort() == null || device.getPort() < 1
                || device.getPort() > 65535 || device.getUnitId() == null || device.getUnitId() < 0
                || device.getUnitId() > 255) {
            session.disconnect();
            throw new ResponseStatusException(CONFLICT, "请检查设备的主机、端口和单元标识");
        }
        return device;
    }

    /** 默认在事务成功提交后才执行，回滚时保留原连接。 */
    @TransactionalEventListener
    void onConnectionChanged(DeviceConnectionChanged event) {
        Session session = sessions.get(event.deviceId());
        if (session != null) {
            release(event.deviceId(), session);
        }
    }

    private void release(long deviceId, Session session) {
        synchronized (session) {
            try {
                session.disconnect();
            } catch (ProtocolException | RuntimeException exception) {
                log.warn("设备 {} 关闭连接失败", deviceId, exception);
            } finally {
                sessions.remove(deviceId, session);
            }
        }
    }

    @Override
    @PreDestroy
    public void close() {
        closed = true;
        sessions.forEach(this::release);
    }

    /**
     * 只保存连接所需的不可变参数，设备名称变更不影响复用。
     *
     * @param host 设备主机名或 IP 地址
     * @param port TCP 端口
     * @param unitId Modbus 单元标识
     */
    private record Endpoint(String host, int port, int unitId) {
    }

    private static final class Session {
        private Endpoint endpoint;
        private int timeoutMs;
        private ProtocolClient client;

        private void disconnect() throws ProtocolException {
            ProtocolClient previous = client;
            client = null;
            if (previous != null) {
                previous.close();
            }
        }

        private void discard(Exception failure) {
            try {
                disconnect();
            } catch (ProtocolException | RuntimeException closeFailure) {
                if (failure != closeFailure) {
                    failure.addSuppressed(closeFailure);
                }
            }
        }
    }
}
