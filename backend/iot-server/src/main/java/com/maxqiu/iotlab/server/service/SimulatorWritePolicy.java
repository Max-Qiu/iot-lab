package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;

import org.springframework.stereotype.Service;

import com.digitalpetri.modbus.FunctionCode;

import com.maxqiu.iotlab.protocol.ModbusReadSpec;
import com.maxqiu.iotlab.protocol.TemperatureSimulator;
import com.maxqiu.iotlab.protocol.enums.ModbusByteOrder;
import com.maxqiu.iotlab.protocol.enums.ModbusDataType;
import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.entity.IotDeviceCommand;
import com.maxqiu.iotlab.server.entity.IotPoint;

import lombok.RequiredArgsConstructor;

/** 白名单与 week06-demo.sql 配对。修改设备地址或把普通点位标成可写均不能扩大授权。 */
@Service
@RequiredArgsConstructor
class SimulatorWritePolicy {
    private static final long DEVICE_ID = 66001L;
    private static final long POINT_ID = 660012L;
    private static final Byte ENABLED = (byte) 1;
    private static final BigDecimal SCALE = new BigDecimal("0.1");

    private final IotDeviceService devices;
    private final IotPointService points;
    private final IotCollectTaskService tasks;

    /** 在设备锁内重新检查映射，只取所属任务的超时，写命令不继承重试次数。 */
    int validateAndGetTimeoutMs(IotDeviceCommand command) {
        if (command.getDeviceId() != DEVICE_ID || command.getPointId() != POINT_ID) {
            throw new IllegalArgumentException("只允许写入本机温控器的设定值点位");
        }
        IotDevice device = devices.getById(DEVICE_ID);
        if (device == null || !ENABLED.equals(device.getEnabled()) || !"TEMP_SIM_01".equals(device.getDeviceCode())
                || !"TEMPERATURE".equals(device.getDeviceType()) || !TemperatureSimulator.HOST.equals(device.getHost())
                || !Integer.valueOf(TemperatureSimulator.PORT).equals(device.getPort())
                || !Integer.valueOf(TemperatureSimulator.UNIT_ID).equals(device.getUnitId())) {
            throw new IllegalArgumentException("设备未启用或不符合模拟器白名单");
        }
        IotPoint point = points.getById(POINT_ID);
        if (point == null || !command.getDeviceId().equals(point.getDeviceId())
                || !"SETPOINT".equals(point.getPointCode()) || !ENABLED.equals(point.getEnabled())
                || !ENABLED.equals(point.getWritable())) {
            throw new IllegalArgumentException("设定值点位不存在、不属于该设备、已停用或不可写");
        }
        ModbusReadSpec spec = PointRules.readSpec(point);
        if (spec.function() != FunctionCode.READ_HOLDING_REGISTERS
                || spec.address() != TemperatureSimulator.SETPOINT_ADDRESS || spec.type() != ModbusDataType.UINT16
                || spec.order() != ModbusByteOrder.ABCD || SCALE.compareTo(spec.scaleFactor()) != 0
                || spec.valueOffset().signum() != 0 || !"℃".equals(point.getUnit())) {
            throw new IllegalArgumentException("设定值地址或解码规则与模拟器不符");
        }
        TemperatureSimulator.encodeSetpoint(command.getTargetValue());
        IotCollectTask task = point.getCollectTaskId() == null ? null : tasks.getById(point.getCollectTaskId());
        if (task == null || !command.getDeviceId().equals(task.getDeviceId()) || task.getTimeoutMs() == null
                || task.getTimeoutMs() <= 0) {
            throw new IllegalArgumentException("点位所属任务或超时配置无效");
        }
        return task.getTimeoutMs();
    }
}
