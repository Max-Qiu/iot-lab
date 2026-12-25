package com.maxqiu.iotlab.protocol;

import com.maxqiu.iotlab.protocol.enums.ModbusByteOrder;
import com.maxqiu.iotlab.protocol.enums.ModbusDataType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 以设备返回的原始字节为输入，独立验证单点解码，无需启动模拟器。 */
class RegisterDecoderTest {
    private static final HexFormat HEX = HexFormat.ofDelimiter(" ");

    /**
     * 每行依次给出类型、设备字节顺序、原始字节和解码值。
     * 同一组 FF FF 在 INT16 和 UINT16 中含义不同，可检出未处理符号位的错误。
     */
    @ParameterizedTest
    @CsvSource({
            "INT16,   ABCD, 00 00,       0",
            "INT16,   ABCD, 7F FF,       32767",
            "INT16,   ABCD, 80 00,       -32768",
            "INT16,   ABCD, FF FF,       -1",
            "UINT16,  ABCD, 00 00,       0",
            "UINT16,  ABCD, 80 00,       32768",
            "UINT16,  ABCD, FF FF,       65535",
            "UINT32,  ABCD, 00 00 00 00, 0",
            "UINT32,  ABCD, 80 00 00 00, 2147483648",
            "UINT32,  ABCD, FF FF FF FF, 4294967295",
            "UINT32,  ABCD, 89 AB CD EF, 2309737967",
            "UINT32,  CDAB, CD EF 89 AB, 2309737967",
            "UINT32,  BADC, AB 89 EF CD, 2309737967",
            "UINT32,  DCBA, EF CD AB 89, 2309737967",
            "FLOAT32, ABCD, 42 F6 E9 79, 123.456",
            "FLOAT32, CDAB, E9 79 42 F6, 123.456",
            "FLOAT32, BADC, F6 42 79 E9, 123.456",
            "FLOAT32, DCBA, 79 E9 F6 42, 123.456",
            "FLOAT32, ABCD, C1 48 00 00, -12.5",
            "FLOAT32, ABCD, 3D CC CC CD, 0.1",
            "FLOAT32, ABCD, 80 00 00 00, 0"
    })
    void decodesNumericValue(ModbusDataType type, ModbusByteOrder order, String hex, BigDecimal expected) {
        byte[] wireBytes = HEX.parseHex(hex);
        BigDecimal actual = RegisterDecoder.decodeNumber(wireBytes, type, order);

        // BigDecimal 的 0 和 0.0 数值相同，比较时忽略小数位数。
        assertEquals(0, expected.compareTo(actual), () -> "预期 " + expected + "，实际 " + actual);
        assertArrayEquals(HEX.parseHex(hex), wireBytes);
    }

    /** 先按类型解码，再乘比例、加偏移。最后一行用小数验证计算过程没有引入 double 误差。 */
    @ParameterizedTest
    @CsvSource({
            "UINT16,  ABCD, 08 9D,       0.1,  0,    220.5",
            "UINT16,  ABCD, 02 0B,       0.01, 0,    5.23",
            "INT16,   ABCD, FF 9C,       0.1,  0,    -10.0",
            "UINT16,  ABCD, 02 8A,       0.1,  -40,  25.0",
            "UINT32,  CDAB, E2 40 00 01, 0.01, 0,    1234.56",
            "FLOAT32, CDAB, 00 00 41 CC, 2,    -1,   50.0",
            "FLOAT32, ABCD, 3D CC CC CD, 0.1,  0.02, 0.03"
    })
    void appliesScaleThenOffset(ModbusDataType type, ModbusByteOrder order, String hex,
                                BigDecimal scale, BigDecimal offset, BigDecimal expected) {
        BigDecimal actual = RegisterDecoder.decodeNumber(HEX.parseHex(hex), type, order, scale, offset);
        assertEquals(0, expected.compareTo(actual), () -> "预期 " + expected + "，实际 " + actual);
    }

    /** 字序配错仍可能得到合法整数，需要用设备的已知读数核对。 */
    @Test
    void showsEffectOfWrongWordOrder() {
        byte[] wireBytes = HEX.parseHex("E2 40 00 01");
        assertEquals(BigDecimal.valueOf(123456),
                RegisterDecoder.decodeNumber(wireBytes, ModbusDataType.UINT32, ModbusByteOrder.CDAB));
        assertEquals(BigDecimal.valueOf(3795845121L),
                RegisterDecoder.decodeNumber(wireBytes, ModbusDataType.UINT32, ModbusByteOrder.ABCD));
    }

    /** FC01 和 FC02 的第一个点位位于最低位。其他位为 1 时，首个点位仍可能为 false。 */
    @ParameterizedTest
    @CsvSource({"00, false", "01, true", "02, false", "80, false", "FF, true"})
    void readsFirstBit(String hex, boolean expected) {
        assertEquals(expected, RegisterDecoder.decodeBoolean(HEX.parseHex(hex)));
    }

    /** NaN、正无穷和负无穷均不能作为测量值。最后一行验证先还原字序再检查 NaN。 */
    @ParameterizedTest
    @CsvSource({
            "ABCD, 7F C0 00 00",
            "ABCD, 7F 80 00 00",
            "ABCD, FF 80 00 00",
            "CDAB, 00 00 7F C0"
    })
    void rejectsNonFiniteFloat(ModbusByteOrder order, String hex) {
        byte[] wireBytes = HEX.parseHex(hex);
        assertThrows(IllegalArgumentException.class,
                () -> RegisterDecoder.decodeNumber(wireBytes, ModbusDataType.FLOAT32, order));
    }

    /** 严格检查单点边界，防止把缺失的字节补零或静默丢弃下一个点位。 */
    @ParameterizedTest
    @CsvSource({"INT16, 1", "UINT16, 4", "UINT32, 0", "UINT32, 2", "FLOAT32, 3", "FLOAT32, 6"})
    void rejectsWrongRegisterLength(ModbusDataType type, int byteCount) {
        assertThrows(IllegalArgumentException.class,
                () -> RegisterDecoder.decodeNumber(new byte[byteCount], type, ModbusByteOrder.ABCD));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void requiresOneByteForSingleBoolean(int byteCount) {
        assertThrows(IllegalArgumentException.class, () -> RegisterDecoder.decodeBoolean(new byte[byteCount]));
    }

    @ParameterizedTest
    @EnumSource(value = ModbusByteOrder.class, names = "ABCD", mode = EnumSource.Mode.EXCLUDE)
    void rejectsSwapsForSingleRegister(ModbusByteOrder order) {
        assertThrows(IllegalArgumentException.class,
                () -> RegisterDecoder.decodeNumber(new byte[2], ModbusDataType.UINT16, order));
    }

    @Test
    void rejectsBooleanAsNumber() {
        assertThrows(IllegalArgumentException.class,
                () -> RegisterDecoder.decodeNumber(new byte[1], ModbusDataType.BOOL, ModbusByteOrder.ABCD));
    }
}
