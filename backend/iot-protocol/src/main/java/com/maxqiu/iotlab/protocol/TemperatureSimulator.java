package com.maxqiu.iotlab.protocol;

import java.math.BigDecimal;

import com.maxqiu.iotlab.protocol.enums.ModbusByteOrder;
import com.maxqiu.iotlab.protocol.enums.ModbusDataType;

/** 第 6 周本机模拟器的受限写入入口。采集客户端不暴露写功能，调用方不能指定其他设备或寄存器。 */
public final class TemperatureSimulator {
    public static final String HOST = "127.0.0.1";
    public static final int PORT = 15601;
    public static final int UNIT_ID = 1;
    public static final int SETPOINT_ADDRESS = 1;
    private static final BigDecimal MIN_CELSIUS = BigDecimal.TEN;
    private static final BigDecimal MAX_CELSIUS = BigDecimal.valueOf(90);
    private static final BigDecimal SCALE = new BigDecimal("0.1");

    private TemperatureSimulator() {
    }

    /** 设定值必须能精确换算为 0.1 ℃ 的整数倍，避免将请求静默舍入为另一个温度。 */
    public static int encodeSetpoint(BigDecimal targetCelsius) {
        if (targetCelsius == null || targetCelsius.compareTo(MIN_CELSIUS) < 0
                || targetCelsius.compareTo(MAX_CELSIUS) > 0) {
            throw new IllegalArgumentException("模拟设定温度必须在 10.0 至 90.0 ℃ 之间");
        }
        try {
            return targetCelsius.movePointRight(1).intValueExact();
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("模拟设定温度步长为 0.1 ℃", exception);
        }
    }

    /**
     * 建连前检查范围。用同一条短连接完成一次 FC06 和一次 FC03，不走采集重试流程。
     *
     * @param targetCelsius 设定温度，单位 ℃
     * @param timeoutMs 建连及每次请求各自的超时时间，单位毫秒
     * @return 从设定值寄存器实际读回的温度，单位 ℃
     * @throws ProtocolException 通信失败、设备拒绝、回显或读回校验失败
     */
    public static BigDecimal writeAndVerify(BigDecimal targetCelsius, int timeoutMs) throws ProtocolException {
        int rawValue = encodeSetpoint(targetCelsius);
        if (timeoutMs <= 0) {
            throw new IllegalArgumentException("超时时间必须为正数");
        }
        try (ModbusReader client = new ModbusReader(HOST, PORT, UNIT_ID, timeoutMs)) {
            byte[] actual = client.writeSingleRegisterAndVerify(SETPOINT_ADDRESS, rawValue);
            return RegisterDecoder.decodeNumber(actual, ModbusDataType.UINT16, ModbusByteOrder.ABCD, SCALE,
                    BigDecimal.ZERO);
        }
    }
}
