package com.maxqiu.iotlab.protocol;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.TimeUnit;

import com.digitalpetri.modbus.FunctionCode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import com.maxqiu.iotlab.protocol.BatchReadPlanner.ReadBlock;
import com.maxqiu.iotlab.protocol.enums.ModbusByteOrder;
import com.maxqiu.iotlab.protocol.enums.ModbusDataType;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/** 仅显式运行。先启动独立的 week06_temperature.py，测试期间不要由其他客户端修改设定值。 */
class TemperatureSimulatorIT {
    private static final int TIMEOUT_MS = 2000;
    private static final BigDecimal INITIAL = new BigDecimal("25.0");
    private static final BigDecimal HIGH = new BigDecimal("85.5");
    private static final ModbusReadSpec TEMPERATURE = spec(0);
    private static final ModbusReadSpec SETPOINT = spec(TemperatureSimulator.SETPOINT_ADDRESS);
    private static final ReadBlock BOTH = BatchReadPlanner.plan(List.of(TEMPERATURE, SETPOINT)).getFirst();

    @Test
    void readsBackSetpointAndObservesHeatingAndCoolingFromAnotherConnection() throws Exception {
        try (ProtocolClient monitor = new ModbusReader(TemperatureSimulator.HOST, TemperatureSimulator.PORT,
                TemperatureSimulator.UNIT_ID, TIMEOUT_MS)) {
            // 先确认模拟器处于初始状态，避免覆盖其他实验的设定。
            assertEquals(INITIAL, measure(monitor, INITIAL));
            write(HIGH);
            try {
                awaitTemperature(monitor, HIGH);
                // 让每秒采集一次的演示任务有足够时间观察持续超限。
                TimeUnit.SECONDS.sleep(2);
            } finally {
                write(INITIAL);
            }
            awaitTemperature(monitor, INITIAL);
        }
    }

    private static ModbusReadSpec spec(int address) {
        return new ModbusReadSpec(FunctionCode.READ_HOLDING_REGISTERS, address, ModbusDataType.UINT16,
                ModbusByteOrder.ABCD, new BigDecimal("0.1"), BigDecimal.ZERO);
    }

    private static void write(BigDecimal target) throws ProtocolException {
        BigDecimal actual = TemperatureSimulator.writeAndVerify(target, TIMEOUT_MS);
        assertEquals(target, actual);
        System.out.printf("FC06 写入设定值 %s ℃，FC03 读回 %s ℃%n", target, actual);
    }

    private static BigDecimal measure(ProtocolClient monitor, BigDecimal expectedSetpoint) throws ProtocolException {
        byte[] data = monitor.read(BOTH);
        assertEquals(expectedSetpoint, SETPOINT.decode(BOTH.extract(BOTH.points().get(1), data)));
        return (BigDecimal) TEMPERATURE.decode(BOTH.extract(BOTH.points().getFirst(), data));
    }

    private static void awaitTemperature(ProtocolClient monitor, BigDecimal target) throws Exception {
        long startNanos = System.nanoTime();
        while (System.nanoTime() - startNanos < TimeUnit.SECONDS.toNanos(12)) {
            BigDecimal current = measure(monitor, target);
            if (current.compareTo(target) == 0) {
                System.out.printf("实测温度已达到 %s ℃%n", current);
                return;
            }
            TimeUnit.MILLISECONDS.sleep(250);
        }
        fail("实测温度未在规定时间内达到 " + target + " ℃");
    }

    @AfterAll
    static void releaseSharedResources() {
        ModbusReader.releaseSharedResources();
    }
}
