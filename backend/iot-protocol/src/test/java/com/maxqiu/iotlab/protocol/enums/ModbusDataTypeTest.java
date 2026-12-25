package com.maxqiu.iotlab.protocol.enums;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 验证单个点位的位数与 Modbus 读请求中数量字段的对应关系。 */
class ModbusDataTypeTest {
    /**
     * 每行依次给出数据类型、占用位数和请求数量。JUnit 为每行单独执行一次测试。
     * BOOL 的数量 1 表示读 1 位，INT16 和 UINT16 的数量 1 表示读 1 个寄存器。
     */
    @ParameterizedTest
    @CsvSource({
            "BOOL,     1, 1",
            "INT16,   16, 1",
            "UINT16,  16, 1",
            "UINT32,  32, 2",
            "FLOAT32, 32, 2"
    })
    void determinesSinglePointReadQuantity(ModbusDataType dataType, int bitCount, int readQuantity) {
        assertEquals(bitCount, dataType.getBitCount());
        // 例如 FLOAT32 的响应数据有 4 字节，但请求数量应填 2，因为每个寄存器占 2 字节。
        assertEquals(readQuantity, dataType.getReadQuantity());
    }
}
