package com.maxqiu.iotlab.protocol;

import com.maxqiu.iotlab.protocol.enums.ModbusByteOrder;
import com.maxqiu.iotlab.protocol.enums.ModbusDataType;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.util.BitSet;
import java.util.Objects;

/**
 * 将单个 Modbus 点位的数据字节解码为数值或开关状态。
 *
 * <p>调用方先移除报头、功能码和字节计数。一次读取多个点位时，按点位表切分数据后再解码。
 * 例如电表返回的 08 9D 02 0B 包含两个 UINT16 点位，应分别传入 08 9D 和 02 0B。
 */
public final class RegisterDecoder {
    private RegisterDecoder() {
    }

    /**
     * 解码 FC03 或 FC04 的单个数值点位，返回尚未应用倍率和偏移量的值。
     * 单寄存器使用 ABCD 表示保持原顺序，双寄存器按设备手册配置排列。
     *
     * @throws IllegalArgumentException 数据长度、类型或排列不适用，或浮点值为 NaN 或无穷大
     */
    public static BigDecimal decodeNumber(byte[] wireBytes, ModbusDataType dataType, ModbusByteOrder byteOrder) {
        Objects.requireNonNull(wireBytes, "寄存器数据不能为空");
        Objects.requireNonNull(dataType, "数据类型不能为空");
        Objects.requireNonNull(byteOrder, "字节顺序不能为空");

        // ByteBuffer 默认按大端读取。先确定点位边界和排列，再按类型解释同一组二进制位。
        return switch (dataType) {
            case INT16 -> BigDecimal.valueOf(readSingleRegister(wireBytes, byteOrder));
            case UINT16 -> BigDecimal.valueOf(Short.toUnsignedInt(readSingleRegister(wireBytes, byteOrder)));
            case UINT32 -> {
                int bits = ByteBuffer.wrap(byteOrder.toAbcd(wireBytes)).getInt();
                // 最高位为 1 时，直接将 int 转成 long 会发生符号扩展。
                yield BigDecimal.valueOf(Integer.toUnsignedLong(bits));
            }
            case FLOAT32 -> {
                float value = ByteBuffer.wrap(byteOrder.toAbcd(wireBytes)).getFloat();
                if (!Float.isFinite(value)) {
                    throw new IllegalArgumentException("FLOAT32 解码结果不是有限数：" + value);
                }
                // 采用单精度值的十进制表示，避免先扩为 double 后把 0.1 显示为 0.10000000149011612。
                yield new BigDecimal(Float.toString(value));
            }
            case BOOL -> throw new IllegalArgumentException("BOOL 点位请使用 decodeBoolean 解码");
        };
    }

    /** 工程值 = 解码值 × 比例 + 偏移量。保留运算精度，显示时再按点位要求取舍小数位。 */
    public static BigDecimal decodeNumber(byte[] wireBytes, ModbusDataType dataType, ModbusByteOrder byteOrder,
                                          BigDecimal scaleFactor, BigDecimal valueOffset) {
        Objects.requireNonNull(scaleFactor, "比例不能为空");
        Objects.requireNonNull(valueOffset, "偏移量不能为空");
        BigDecimal rawValue = decodeNumber(wireBytes, dataType, byteOrder);
        return rawValue.multiply(scaleFactor).add(valueOffset);
    }

    /**
     * 解码 FC01 或 FC02 的单点响应。首个请求地址对应首字节的最低位，其他位不参与判断。
     * 单点读取也会返回完整的一个字节，空响应不能当作关闭状态。
     */
    public static boolean decodeBoolean(byte[] wireBytes) {
        Objects.requireNonNull(wireBytes, "开关数据不能为空");
        if (wireBytes.length != 1) {
            throw new IllegalArgumentException("单个 BOOL 点位需要 1 个字节，实际收到 " + wireBytes.length + " 个");
        }
        return BitSet.valueOf(wireBytes).get(0);
    }

    private static short readSingleRegister(byte[] wireBytes, ModbusByteOrder byteOrder) {
        if (wireBytes.length != Short.BYTES) {
            throw new IllegalArgumentException("16 位点位需要 2 个字节，实际收到 " + wireBytes.length + " 个");
        }
        if (byteOrder != ModbusByteOrder.ABCD) {
            throw new IllegalArgumentException("单寄存器点位按高字节在前读取，字节顺序应为 ABCD");
        }
        return ByteBuffer.wrap(wireBytes).getShort();
    }
}
