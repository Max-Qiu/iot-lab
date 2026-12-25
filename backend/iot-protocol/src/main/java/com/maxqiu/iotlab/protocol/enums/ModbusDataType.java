package com.maxqiu.iotlab.protocol.enums;

/** 设备手册中单个点位的数据类型，括号内为该值占用的位数。 */
public enum ModbusDataType {
    BOOL(1),
    INT16(16),
    UINT16(16),
    UINT32(32),
    FLOAT32(32);

    private final int bitCount;

    ModbusDataType(int bitCount) {
        this.bitCount = bitCount;
    }

    public int getBitCount() {
        return bitCount;
    }

    /**
     * 返回读取一个点位时请求 PDU 中的数量。FC01、FC02 按位计数，FC03、FC04 按寄存器计数。
     * 例如 FLOAT32 占 32 位，需要读取两个 16 位寄存器，响应数据共 4 字节。
     */
    public int getReadQuantity() {
        return this == BOOL ? 1 : bitCount / Short.SIZE;
    }
}
