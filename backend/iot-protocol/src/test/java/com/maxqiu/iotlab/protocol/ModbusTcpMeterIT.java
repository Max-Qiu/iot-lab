package com.maxqiu.iotlab.protocol;

import com.digitalpetri.modbus.Modbus;
import com.digitalpetri.modbus.client.ModbusClient.ModbusClientAutoCloseable;
import com.digitalpetri.modbus.client.ModbusTcpClient;
import com.digitalpetri.modbus.exceptions.ModbusResponseException;
import com.digitalpetri.modbus.pdu.ReadHoldingRegistersRequest;
import com.digitalpetri.modbus.pdu.ReadHoldingRegistersResponse;
import com.digitalpetri.modbus.tcp.Netty;
import com.digitalpetri.modbus.tcp.client.NettyTcpClientTransport;
import com.maxqiu.iotlab.protocol.enums.ModbusByteOrder;
import com.maxqiu.iotlab.protocol.enums.ModbusDataType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 使用 digitalpetri 的 Modbus TCP 客户端读取第 1 周的模拟电表，验证 FC03 正常响应和异常响应。
 *
 * <p>先启动仓库中的 {@code simulator/server.py}，再单独运行本类。两个用例都通过本机 TCP 连接
 * 访问模拟器，无需启动 Spring Boot 或 MySQL。
 *
 * <p>对照第 1 周手写 Socket 的实现，客户端库负责组装 MBAP 报头、收发报文和解析响应。
 * 先核对寄存器原始字节，再按电表点位表分别解码电压和电流，便于区分通信与换算问题。
 */
class ModbusTcpMeterIT {
    // 对应模拟器的 SimDevice(id=1)。Unit ID 在 MBAP 报头中标识设备，寄存器地址在请求 PDU 中。
    private static final int UNIT_ID = 1;
    private static final HexFormat HEX = HexFormat.ofDelimiter(" ").withUpperCase();

    /** 每个用例创建独立客户端，调用 open() 时才建立 TCP 连接。 */
    private static ModbusTcpClient createClient() {
        NettyTcpClientTransport transport = NettyTcpClientTransport.create(config -> config
                .setHostname("127.0.0.1")
                .setPort(1502)
                // 限制单次 TCP 建连的等待时间。首次连接失败后不在后台持续重试。
                .setConnectTimeout(Duration.ofSeconds(2))
                .setConnectPersistent(false)
                // 已建立的连接意外断开后，等下次需要连接时再尝试重连。
                .setReconnectLazy(true));

        // 请求超时单独配置。即使 TCP 已连通，模拟器也可能未在规定时间内返回 Modbus 响应。
        return ModbusTcpClient.create(transport, config -> config.setRequestTimeout(Duration.ofSeconds(2)));
    }

    @Test
    void readsVoltageAndCurrentRegisters() throws Exception {
        ModbusTcpClient client = createClient();
        // open() 返回的句柄负责断开连接。即使读取或断言失败，退出 try 块时也会自动关闭。
        try (ModbusClientAutoCloseable connection = client.open()) {
            // 请求 PDU 为 03 | 00 00 | 00 02，依次为功能码、零基起始地址和寄存器数量。
            // 每个保持寄存器占 2 字节，因此读取地址 0、1 共得到 4 个数据字节。
            ReadHoldingRegistersRequest request = new ReadHoldingRegistersRequest(0, 2);
            ReadHoldingRegistersResponse response = client.readHoldingRegisters(UNIT_ID, request);

            // 响应 PDU 为 03 | 04 | 08 9D | 02 0B。库已解析功能码 03 和字节数 04，
            // registers() 只返回后 4 个字节，按地址顺序排列，每个寄存器的高字节在前。
            byte[] registers = response.registers();
            System.out.println("FC03 读取保持寄存器，单元标识 " + UNIT_ID
                    + "，起始地址 " + request.address() + "，寄存器数量 " + request.quantity()
                    + "，原始字节 " + HEX.formatHex(registers));

            // 模拟器预置的电压原始值为 2205（0x089D），电流原始值为 523（0x020B）。
            // 直接比较字节数组，同时验证数据长度、内容和顺序，避免依赖控制台的显示格式。
            assertArrayEquals(HEX.parseHex("08 9D 02 0B"), registers);

            // 两个点位各占 2 字节，电压每个计数为 0.1 V，电流每个计数为 0.01 A。
            BigDecimal voltage = RegisterDecoder.decodeNumber(Arrays.copyOfRange(registers, 0, 2),
                    ModbusDataType.UINT16, ModbusByteOrder.ABCD, new BigDecimal("0.1"), BigDecimal.ZERO);
            BigDecimal current = RegisterDecoder.decodeNumber(Arrays.copyOfRange(registers, 2, 4),
                    ModbusDataType.UINT16, ModbusByteOrder.ABCD, new BigDecimal("0.01"), BigDecimal.ZERO);
            System.out.println("电压 " + voltage + " V，电流 " + current + " A");
            assertEquals(new BigDecimal("220.5"), voltage);
            assertEquals(new BigDecimal("5.23"), current);
        }
    }

    @Test
    void reportsIllegalAddressWhenReadExtendsPastMeter() throws Exception {
        ModbusTcpClient client = createClient();
        try (ModbusClientAutoCloseable connection = client.open()) {
            // 从地址 1 连读 2 个寄存器会覆盖地址 1、2。模拟器只配置了 0、1，整次请求应失败。
            ReadHoldingRegistersRequest request = new ReadHoldingRegistersRequest(1, 2);
            // 必须收到设备的异常响应。连接失败或请求超时都不能证明设备正确识别了越界地址。
            ModbusResponseException error = assertThrows(ModbusResponseException.class,
                    () -> client.readHoldingRegisters(UNIT_ID, request));

            // 异常响应 PDU 为 83 02。0x83 是原功能码 0x03 的最高位置 1 后的结果。
            // 库通过 getFunctionCode() 返回原功能码，通过 getExceptionCode() 返回非法数据地址码 0x02。
            assertEquals(0x03, error.getFunctionCode());
            assertEquals(0x02, error.getExceptionCode());
        }
    }

    /**
     * 每个用例结束时只断开自己的连接。等本类所有用例结束后，再统一释放客户端共用的
     * Netty 事件循环和 Modbus 线程池，避免在另一个用例仍需通信时提前关闭共享资源。
     */
    @AfterAll
    static void releaseSharedResources() {
        Netty.releaseSharedResources();
        Modbus.releaseSharedResources();
    }
}
