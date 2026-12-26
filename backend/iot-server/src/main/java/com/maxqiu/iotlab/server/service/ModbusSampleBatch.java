package com.maxqiu.iotlab.server.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import com.maxqiu.iotlab.protocol.BatchReadPlanner;
import com.maxqiu.iotlab.protocol.BatchReadPlanner.Point;
import com.maxqiu.iotlab.protocol.BatchReadPlanner.ReadBlock;
import com.maxqiu.iotlab.protocol.ModbusReadSpec;
import com.maxqiu.iotlab.protocol.ProtocolClient;
import com.maxqiu.iotlab.protocol.ProtocolException;
import com.maxqiu.iotlab.server.entity.IotPoint;
import com.maxqiu.iotlab.server.telemetry.PointSample;
import com.maxqiu.iotlab.server.telemetry.PointSample.FailureType;

/** 每次自动采集单独创建。只保留本次尝试的结果，重连后重新规划和读取所有点位。 */
final class ModbusSampleBatch {
    private static final HexFormat HEX = HexFormat.ofDelimiter(" ").withUpperCase();

    private final long deviceId;
    private final List<IotPoint> selected;
    private final PointSample[] samples;
    private final List<Integer> positions = new ArrayList<>();
    private final List<ReadBlock> blocks;

    ModbusSampleBatch(long deviceId, List<IotPoint> selected) {
        this.deviceId = deviceId;
        this.selected = selected;
        samples = new PointSample[selected.size()];
        List<ModbusReadSpec> specs = new ArrayList<>();
        for (int index = 0; index < selected.size(); index++) {
            IotPoint point = selected.get(index);
            try {
                specs.add(PointRules.readSpec(point));
                // 过滤错误配置后，规划器的下标与原点位列表可能不一致。
                positions.add(index);
            } catch (IllegalArgumentException exception) {
                samples[index] = PointSample.bad(deviceId, point.getId(), null, LocalDateTime.now(),
                        FailureType.CONFIGURATION, exception.getMessage());
            }
        }
        blocks = BatchReadPlanner.plan(specs);
    }

    CollectionAttempt collect(DeviceSessionManager sessions, int timeoutMs) {
        if (blocks.isEmpty()) {
            return new CollectionAttempt(List.of(samples), null);
        }
        try {
            return sessions.execute(deviceId, timeoutMs, DeviceSessionManager.Mode.TASK, this::read);
        } catch (ProtocolException exception) {
            // 会话管理器已完成连接清理。建连失败影响全部有效点位，读到一半中断则保留已读结果。
            LocalDateTime failedAt = LocalDateTime.now();
            // 规划器按功能码重排过请求，首个原始点位不一定属于已尝试的块。
            boolean interrupted = positions.stream().anyMatch((Integer index) -> samples[index] != null);
            for (int index : positions) {
                if (samples[index] == null) {
                    samples[index] = PointSample.bad(deviceId, selected.get(index).getId(), null, failedAt,
                            interrupted ? FailureType.NOT_READ : classify(exception),
                            interrupted ? "前序读取中断，本次未读取" : exception.getMessage());
                }
            }
            return new CollectionAttempt(List.of(samples), exception);
        }
    }

    private CollectionAttempt read(ProtocolClient client, DeviceReadState state) throws ProtocolException {
        for (ReadBlock block : blocks) {
            try {
                byte[] data = client.read(block);
                LocalDateTime receivedAt = LocalDateTime.now();
                for (Point point : block.points()) {
                    int index = positions.get(point.index());
                    byte[] bytes = block.extract(point, data);
                    state.received(receivedAt);
                    samples[index] = decode(selected.get(index).getId(), point.spec(), bytes, receivedAt);
                    if (samples[index].quality() == PointSample.Quality.GOOD) {
                        state.decoded();
                    }
                }
            } catch (ProtocolException exception) {
                LocalDateTime failedAt = LocalDateTime.now();
                for (Point point : block.points()) {
                    int index = positions.get(point.index());
                    samples[index] = PointSample.bad(deviceId, selected.get(index).getId(), null, failedAt,
                            classify(exception), exception.getMessage());
                }
                // 设备明确返回异常码时仍可继续读其他块。其余异常交给会话管理器丢弃连接。
                if (exception.getKind() != ProtocolException.Kind.DEVICE_RESPONSE) {
                    throw exception;
                }
                state.received(failedAt);
            }
        }
        return new CollectionAttempt(List.of(samples), null);
    }

    private PointSample decode(long pointId, ModbusReadSpec spec, byte[] bytes, LocalDateTime receivedAt) {
        String raw = HEX.formatHex(bytes);
        try {
            return PointSample.good(deviceId, pointId, spec.decode(bytes), raw, receivedAt);
        } catch (IllegalArgumentException exception) {
            return PointSample.bad(deviceId, pointId, raw, receivedAt, FailureType.DECODE, exception.getMessage());
        }
    }

    private static FailureType classify(ProtocolException exception) {
        return switch (exception.getKind()) {
            case CONNECTION -> FailureType.CONNECTION;
            case TIMEOUT -> FailureType.TIMEOUT;
            case COMMUNICATION -> FailureType.COMMUNICATION;
            case DEVICE_RESPONSE -> FailureType.DEVICE_RESPONSE;
            case INVALID_RESPONSE -> FailureType.INVALID_RESPONSE;
        };
    }
}
