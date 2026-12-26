package com.maxqiu.iotlab.server.service;

import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.maxqiu.iotlab.protocol.BatchReadPlanner;
import com.maxqiu.iotlab.protocol.BatchReadPlanner.Point;
import com.maxqiu.iotlab.protocol.BatchReadPlanner.ReadBlock;
import com.maxqiu.iotlab.protocol.ModbusReadSpec;
import com.maxqiu.iotlab.protocol.ProtocolClient;
import com.maxqiu.iotlab.protocol.ProtocolException;
import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.entity.IotPoint;
import com.maxqiu.iotlab.server.service.DeviceSessionManager.Mode;
import com.maxqiu.iotlab.server.vo.ConnectionResultVO;
import com.maxqiu.iotlab.server.vo.ReadingVO;

import lombok.RequiredArgsConstructor;

import static org.springframework.http.HttpStatus.BAD_GATEWAY;
import static org.springframework.http.HttpStatus.CONFLICT;

@Service
@RequiredArgsConstructor
public class MeterReadService {
    private static final int DEFAULT_TIMEOUT_MS = 2000;
    private static final HexFormat HEX = HexFormat.ofDelimiter(" ").withUpperCase();
    private final IotCollectTaskService tasks;
    private final IotPointService points;
    private final DeviceSessionManager sessions;

    /** 只验证 TCP 握手。Unit ID 和寄存器地址是否有效，需在实际试读时确认。 */
    public ConnectionResultVO testConnection(long deviceId) throws ProtocolException {
        return sessions.execute(deviceId, DEFAULT_TIMEOUT_MS, Mode.PROBE,
                (ProtocolClient client) -> new ConnectionResultVO(deviceId, true));
    }

    /** 允许未分配任务的点位单独试读，便于配置阶段核对设备手册。 */
    public ReadingVO readPoint(long pointId) throws ProtocolException {
        IotPoint point = points.requirePoint(pointId);
        ModbusReadSpec spec = PointRules.readSpec(point);
        return sessions.execute(point.getDeviceId(), DEFAULT_TIMEOUT_MS, Mode.POINT,
                (ProtocolClient client, DeviceReadState state) -> {
                    byte[] bytes = client.read(spec);
                    LocalDateTime receivedAt = LocalDateTime.now();
                    if (bytes.length != Math.ceilDiv(spec.type().getBitCount(), Byte.SIZE)) {
                        ProtocolException failure = new ProtocolException(ProtocolException.Kind.INVALID_RESPONSE,
                                "点位 " + point.getPointCode() + " 响应数据长度错误", null);
                        state.failed(failure, receivedAt);
                        throw new ResponseStatusException(BAD_GATEWAY, failure.getMessage(), failure);
                    }
                    state.received(receivedAt);
                    ReadingVO reading = decode(point, spec, bytes);
                    state.decoded();
                    return reading;
                });
    }

    /** 每次触发重新查询配置，本轮所有读取块共用设备会话。 */
    public List<ReadingVO> execute(long taskId) throws ProtocolException {
        IotCollectTask task = requireActiveTask(taskId);
        List<IotPoint> selected = requirePoints(task.getDeviceId(), taskId);
        // 手动采集先校验全部配置，任一错误均按现有 HTTP 约定返回。
        List<ModbusReadSpec> specs = selected.stream().map(PointRules::readSpec).toList();
        List<ReadBlock> blocks = BatchReadPlanner.plan(specs);
        return sessions.execute(task.getDeviceId(), task.getTimeoutMs(), Mode.TASK,
                (ProtocolClient client, DeviceReadState state) -> readBlocks(client, selected, blocks, state));
    }

    /** 自动采集按点位记录质量，重试与最终交付由调度器决定。 */
    CollectionAttempt collect(long taskId) {
        IotCollectTask task = requireActiveTask(taskId);
        List<IotPoint> selected = requirePoints(task.getDeviceId(), taskId);
        ModbusSampleBatch batch = new ModbusSampleBatch(task.getDeviceId(), selected);
        return batch.collect(sessions, task.getTimeoutMs());
    }

    private IotCollectTask requireActiveTask(long taskId) {
        IotCollectTask task = tasks.requireTask(taskId);
        if (task.getDeviceId() == null) {
            throw new ResponseStatusException(CONFLICT, "采集任务缺少所属设备");
        }
        if (task.getEnabled() == null || task.getEnabled() != 1) {
            throw new ResponseStatusException(CONFLICT, "设备或采集任务已停用");
        }
        if (task.getTimeoutMs() == null || task.getTimeoutMs() <= 0) {
            throw new ResponseStatusException(CONFLICT, "请配置有效的请求超时时间");
        }
        return task;
    }

    private List<IotPoint> requirePoints(long deviceId, long taskId) {
        List<IotPoint> selected = points.listEnabledForTask(deviceId, taskId);
        if (selected.isEmpty()) {
            throw new ResponseStatusException(CONFLICT, "任务没有已启用的点位");
        }
        return selected;
    }

    private List<ReadingVO> readBlocks(ProtocolClient client, List<IotPoint> selected, List<ReadBlock> blocks,
                                       DeviceReadState state) throws ProtocolException {
        ReadingVO[] readings = new ReadingVO[selected.size()];
        for (ReadBlock block : blocks) {
            byte[] data = client.read(block);
            LocalDateTime receivedAt = LocalDateTime.now();
            for (Point point : block.points()) {
                int index = point.index();
                byte[] bytes = block.extract(point, data);
                state.received(receivedAt);
                readings[index] = decode(selected.get(index), point.spec(), bytes);
                state.decoded();
            }
        }
        return List.of(readings);
    }

    private static ReadingVO decode(IotPoint point, ModbusReadSpec spec, byte[] bytes) {
        try {
            return new ReadingVO(point.getId(), point.getPointCode(), point.getFunctionCode(),
                    spec.address(), HEX.formatHex(bytes), spec.decode(bytes), point.getUnit());
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(BAD_GATEWAY, "点位 " + point.getPointCode()
                    + " 解码失败，" + exception.getMessage(), exception);
        }
    }
}
