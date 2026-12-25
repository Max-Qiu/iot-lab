package com.maxqiu.iotlab.protocol.enums;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 验证单个 32 位点位的四种字节排列都能还原为 ABCD 顺序，同时保留原始报文。 */
class ModbusByteOrderTest {
    private static final HexFormat HEX = HexFormat.ofDelimiter(" ");

    /**
     * 每行依次给出设备的排列方式、收到的 4 个字节和预期还原结果。
     * 前四组使用互不相同的字节，便于区分交换两个寄存器（CDAB）和交换字内字节（BADC）。
     */
    @ParameterizedTest
    @CsvSource({
            "ABCD, 12 34 56 78, 12 34 56 78",
            "CDAB, 56 78 12 34, 12 34 56 78",
            "BADC, 34 12 78 56, 12 34 56 78",
            "DCBA, 78 56 34 12, 12 34 56 78",
            // 学习笔记中的累计电量 123456 和浮点数 25.5，均为低字在前。
            "CDAB, E2 40 00 01, 00 01 E2 40",
            "CDAB, 00 00 41 CC, 41 CC 00 00"
    })
    void restoresAbcdWithoutChangingInput(ModbusByteOrder order, String wireHex, String expectedHex) {
        byte[] wireBytes = HEX.parseHex(wireHex);
        byte[] restored = order.toAbcd(wireBytes);

        assertArrayEquals(HEX.parseHex(expectedHex), restored);
        // 从原始文本重新构造输入，检查还原过程有没有覆盖调用方传入的数组。
        assertArrayEquals(HEX.parseHex(wireHex), wireBytes);
        // 即使输入已经是 ABCD，也要返回独立数组，避免后续修改结果时连带改变原始数据。
        assertNotSame(wireBytes, restored);
    }

    /**
     * 只接受恰好 4 字节。3 和 5 覆盖长度边界，6 和 8 模拟误传了包含其他点位的批量响应。
     * 调用方应先按点位切分数据，避免把相邻点位的字节一起重排。
     */
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3, 5, 6, 8})
    void rejectsIncompleteOrMultiplePoints(int byteCount) {
        assertThrows(IllegalArgumentException.class, () -> ModbusByteOrder.CDAB.toAbcd(new byte[byteCount]));
    }

    /** 区分缺少数组引用（null）和已传入数组但长度为 0 两种调用错误。 */
    @Test
    void rejectsMissingBytes() {
        assertThrows(NullPointerException.class, () -> ModbusByteOrder.ABCD.toAbcd(null));
    }
}
