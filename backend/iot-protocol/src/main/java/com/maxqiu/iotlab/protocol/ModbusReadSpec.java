package com.maxqiu.iotlab.protocol;

import java.math.BigDecimal;

import com.digitalpetri.modbus.FunctionCode;

import com.maxqiu.iotlab.protocol.enums.ModbusByteOrder;
import com.maxqiu.iotlab.protocol.enums.ModbusDataType;

/**
 * 保存点位和执行采集时共用的读取规则，确保手动修改的数据库配置也会经过校验。
 *
 * @param function 读取功能码，支持 FC01 至 FC04
 * @param address 零基起始地址，范围 0 至 65535，双寄存器点位最大为 65534
 * @param type 点位数据类型，决定读取数量
 * @param order 字节顺序，单寄存器使用 ABCD，BOOL 留空
 * @param scaleFactor 解码值的比例系数，BOOL 留空
 * @param valueOffset 乘以比例系数后加上的偏移量，BOOL 留空
 */
public record ModbusReadSpec(FunctionCode function, int address, ModbusDataType type, ModbusByteOrder order,
                             BigDecimal scaleFactor, BigDecimal valueOffset) {
    public ModbusReadSpec {
        if (function == null || type == null) {
            throw new IllegalArgumentException("功能码和数据类型不能为空");
        }
        // 地址为 65535 时只剩最后一个寄存器，不能作为 32 位数的起点。
        if (address < 0 || address > 65536 - type.getReadQuantity()) {
            throw new IllegalArgumentException("点位读取范围超出地址 0 至 65535");
        }
        switch (function) {
            case READ_COILS, READ_DISCRETE_INPUTS -> {
                if (type != ModbusDataType.BOOL || order != null || scaleFactor != null || valueOffset != null) {
                    throw new IllegalArgumentException("FC01、FC02 只支持 BOOL，字节顺序、比例和偏移量须留空");
                }
            }
            case READ_HOLDING_REGISTERS, READ_INPUT_REGISTERS -> {
                if (type == ModbusDataType.BOOL || order == null || scaleFactor == null || valueOffset == null) {
                    throw new IllegalArgumentException("FC03、FC04 需要数值类型、字节顺序、比例和偏移量");
                }
                if (type.getReadQuantity() == 1 && order != ModbusByteOrder.ABCD) {
                    throw new IllegalArgumentException("单寄存器点位的字节顺序须为 ABCD");
                }
            }
            default -> throw new IllegalArgumentException("仅读取 FC01 至 FC04");
        }
    }

    public Object decode(byte[] bytes) {
        if (type == ModbusDataType.BOOL) {
            return RegisterDecoder.decodeBoolean(bytes);
        }
        return RegisterDecoder.decodeNumber(bytes, type, order, scaleFactor, valueOffset);
    }
}
