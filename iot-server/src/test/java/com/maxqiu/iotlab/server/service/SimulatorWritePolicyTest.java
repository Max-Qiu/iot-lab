package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.entity.IotDeviceCommand;
import com.maxqiu.iotlab.server.entity.IotPoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SimulatorWritePolicyTest {
    private final IotDeviceService devices = mock(IotDeviceService.class);
    private final IotPointService points = mock(IotPointService.class);
    private final IotCollectTaskService tasks = mock(IotCollectTaskService.class);
    private final SimulatorWritePolicy policy = new SimulatorWritePolicy(devices, points, tasks);
    private final IotDeviceCommand command = new IotDeviceCommand();
    private final IotDevice device = new IotDevice();
    private final IotPoint point = new IotPoint();
    private final IotCollectTask task = new IotCollectTask();

    @BeforeEach
    void configureSimulator() {
        command.setDeviceId(66001L);
        command.setPointId(660012L);
        command.setTargetValue(new BigDecimal("25.0"));
        device.setDeviceCode("TEMP_SIM_01");
        device.setDeviceType("TEMPERATURE");
        device.setHost("127.0.0.1");
        device.setPort(15601);
        device.setUnitId(1);
        device.setEnabled((byte) 1);
        point.setDeviceId(66001L);
        point.setCollectTaskId(66001L);
        point.setPointCode("SETPOINT");
        point.setFunctionCode(3);
        point.setRegisterAddress(1);
        point.setDataType("UINT16");
        point.setByteOrder("ABCD");
        point.setScaleFactor(new BigDecimal("0.1000"));
        point.setValueOffset(BigDecimal.ZERO);
        point.setUnit("℃");
        point.setEnabled((byte) 1);
        point.setWritable((byte) 1);
        task.setDeviceId(66001L);
        task.setTimeoutMs(789);
        when(devices.getById(66001L)).thenReturn(device);
        when(points.getById(660012L)).thenReturn(point);
        when(tasks.getById(66001L)).thenReturn(task);
    }

    @ParameterizedTest
    @ValueSource(strings = {"10", "25.50", "90.0"})
    void acceptsExactSetpoints(String value) {
        command.setTargetValue(new BigDecimal(value));
        assertThat(policy.validateAndGetTimeoutMs(command)).isEqualTo(789);
    }

    @ParameterizedTest
    @ValueSource(strings = {"9.9", "90.1", "25.01"})
    void refusesOutOfRangeAndRounding(String value) {
        command.setTargetValue(new BigDecimal(value));
        assertRejected();
    }

    @Test
    void refusesDifferentDeviceOrPointId() {
        command.setDeviceId(1L);
        assertRejected();
        command.setDeviceId(66001L);
        command.setPointId(660011L);
        assertRejected();
    }

    static Stream<Consumer<IotDevice>> invalidDevices() {
        return Stream.of((IotDevice device) -> device.setEnabled((byte) 0),
                (IotDevice device) -> device.setHost("localhost"),
                (IotDevice device) -> device.setPort(502),
                (IotDevice device) -> device.setUnitId(2),
                (IotDevice device) -> device.setDeviceCode("OTHER"),
                (IotDevice device) -> device.setDeviceType("METER"));
    }

    @ParameterizedTest
    @MethodSource("invalidDevices")
    void rejectsDeviceChanges(Consumer<IotDevice> change) {
        change.accept(device);
        assertRejected();
    }

    static Stream<Consumer<IotPoint>> invalidPoints() {
        return Stream.of((IotPoint point) -> point.setDeviceId(1L),
                (IotPoint point) -> point.setPointCode("OTHER"),
                (IotPoint point) -> point.setEnabled((byte) 0),
                (IotPoint point) -> point.setWritable((byte) 0),
                (IotPoint point) -> point.setRegisterAddress(0),
                (IotPoint point) -> point.setFunctionCode(4),
                (IotPoint point) -> point.setDataType("INT16"),
                (IotPoint point) -> point.setByteOrder("CDAB"),
                (IotPoint point) -> point.setUnit("V"),
                (IotPoint point) -> point.setScaleFactor(BigDecimal.ONE),
                (IotPoint point) -> point.setValueOffset(BigDecimal.ONE),
                (IotPoint point) -> point.setCollectTaskId(null));
    }

    @ParameterizedTest
    @MethodSource("invalidPoints")
    void rejectsPointChanges(Consumer<IotPoint> change) {
        change.accept(point);
        assertRejected();
    }

    @Test
    void requiresValidTaskOfSameDevice() {
        task.setTimeoutMs(0);
        assertRejected();
        task.setTimeoutMs(789);
        task.setDeviceId(1L);
        assertRejected();
    }

    private void assertRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> policy.validateAndGetTimeoutMs(command));
    }
}
