package com.maxqiu.iotlab.server.service;

import com.digitalpetri.modbus.FunctionCode;

import com.maxqiu.iotlab.protocol.ModbusReadSpec;
import com.maxqiu.iotlab.protocol.enums.ModbusByteOrder;
import com.maxqiu.iotlab.protocol.enums.ModbusDataType;
import com.maxqiu.iotlab.server.entity.IotPoint;

/** 将数据库中的数字和字符串转换为协议类型，集中校验组合规则。 */
final class PointRules {
    private PointRules() {
    }

    static ModbusReadSpec readSpec(IotPoint point) {
        if (point.getFunctionCode() == null || point.getRegisterAddress() == null) {
            throw new IllegalArgumentException("功能码和起始地址不能为空");
        }
        FunctionCode function = FunctionCode.from(point.getFunctionCode())
                .orElseThrow(() -> new IllegalArgumentException("未知的 Modbus 功能码"));
        if (point.getWritable() != null && point.getWritable() == 1
                && (function == FunctionCode.READ_DISCRETE_INPUTS || function == FunctionCode.READ_INPUT_REGISTERS)) {
            throw new IllegalArgumentException("离散输入和输入寄存器只允许读取");
        }
        if (point.getDataType() == null || point.getDataType().isBlank()) {
            throw new IllegalArgumentException("数据类型不能为空");
        }
        ModbusDataType type;
        ModbusByteOrder order;
        try {
            type = ModbusDataType.valueOf(point.getDataType());
            order = point.getByteOrder() == null ? null : ModbusByteOrder.valueOf(point.getByteOrder());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("不支持的数据类型或字节顺序", exception);
        }
        return new ModbusReadSpec(function, point.getRegisterAddress(), type, order, point.getScaleFactor(),
                point.getValueOffset());
    }
}
