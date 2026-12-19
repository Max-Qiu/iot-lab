package com.maxqiu.iotlab.server.service;

import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.digitalpetri.modbus.Modbus;
import com.digitalpetri.modbus.exceptions.ModbusException;
import com.digitalpetri.modbus.tcp.Netty;

import com.maxqiu.iotlab.protocol.ModbusReadSpec;
import com.maxqiu.iotlab.protocol.ModbusReader;
import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.entity.IotPoint;
import com.maxqiu.iotlab.server.vo.ConnectionResultVO;
import com.maxqiu.iotlab.server.vo.ReadingVO;

import jakarta.annotation.PreDestroy;

import lombok.RequiredArgsConstructor;

import static org.springframework.http.HttpStatus.BAD_GATEWAY;
import static org.springframework.http.HttpStatus.CONFLICT;

@Service
@RequiredArgsConstructor
public class MeterReadService {
    private static final int DEFAULT_TIMEOUT_MS = 2000;
    private static final HexFormat HEX = HexFormat.ofDelimiter(" ").withUpperCase();
    private final IotDeviceService devices;
    private final IotCollectTaskService tasks;
    private final IotPointService points;

    /** 只验证 TCP 握手。Unit ID 和寄存器地址是否有效，需在实际试读时确认。 */
    public ConnectionResultVO testConnection(long deviceId) throws ModbusException {
        IotDevice device = devices.requireDevice(deviceId);
        try (ModbusReader reader = open(device, DEFAULT_TIMEOUT_MS)) {
            return new ConnectionResultVO(deviceId, true);
        }
    }

    /** 允许未分配任务的点位单独试读，便于配置阶段核对设备手册。 */
    public ReadingVO readPoint(long pointId) throws ModbusException {
        IotPoint point = points.requirePoint(pointId);
        IotDevice device = devices.requireDevice(point.getDeviceId());
        ModbusReadSpec spec = PointRules.readSpec(point);
        try (ModbusReader reader = open(device, DEFAULT_TIMEOUT_MS)) {
            return read(reader, point, spec);
        }
    }

    /** 本阶段每次触发只执行一轮。每次都重新查询配置，数据库查询结束后才建立 TCP 连接。 */
    public List<ReadingVO> execute(long taskId) throws ModbusException {
        IotCollectTask task = tasks.requireTask(taskId);
        if (task.getDeviceId() == null) {
            throw new ResponseStatusException(CONFLICT, "采集任务缺少所属设备");
        }
        IotDevice device = devices.requireDevice(task.getDeviceId());
        if (!isEnabled(device.getEnabled()) || !isEnabled(task.getEnabled())) {
            throw new ResponseStatusException(CONFLICT, "设备或采集任务已停用");
        }
        if (task.getTimeoutMs() == null || task.getTimeoutMs() <= 0) {
            throw new ResponseStatusException(CONFLICT, "请配置有效的请求超时时间");
        }
        List<IotPoint> selected = points.listEnabledForTask(device.getId(), taskId);
        if (selected.isEmpty()) {
            throw new ResponseStatusException(CONFLICT, "任务没有已启用的点位");
        }
        List<ReadingVO> readings = new ArrayList<>();
        try (ModbusReader reader = open(device, task.getTimeoutMs())) {
            for (IotPoint point : selected) {
                readings.add(read(reader, point, PointRules.readSpec(point)));
            }
        }
        return readings;
    }

    private static boolean isEnabled(Byte enabled) {
        return enabled != null && enabled == 1;
    }

    private static ModbusReader open(IotDevice device, int timeoutMs) throws ModbusException {
        if (device.getHost() == null || device.getHost().isBlank()
                || device.getPort() == null || device.getPort() < 1 || device.getPort() > 65535
                || device.getUnitId() == null || device.getUnitId() < 0 || device.getUnitId() > 255) {
            throw new ResponseStatusException(CONFLICT, "请检查设备的主机、端口和单元标识");
        }
        return new ModbusReader(device.getHost(), device.getPort(), device.getUnitId(), timeoutMs);
    }

    private static ReadingVO read(ModbusReader reader, IotPoint point, ModbusReadSpec spec) throws ModbusException {
        byte[] bytes = reader.read(spec);
        try {
            return new ReadingVO(point.getId(), point.getPointCode(), point.getFunctionCode(),
                    spec.address(), HEX.formatHex(bytes), spec.decode(bytes), point.getUnit());
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(BAD_GATEWAY, "点位 " + point.getPointCode()
                    + " 解码失败，" + exception.getMessage(), exception);
        }
    }

    /** Netty 和 Modbus 线程由多个客户端共享，应用退出时统一释放。 */
    @PreDestroy
    void releaseSharedResources() {
        Netty.releaseSharedResources();
        Modbus.releaseSharedResources();
    }
}
