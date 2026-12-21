package com.maxqiu.iotlab.protocol;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.HexFormat;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.digitalpetri.modbus.FunctionCode;
import com.digitalpetri.modbus.exceptions.ModbusException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import com.maxqiu.iotlab.protocol.enums.ModbusByteOrder;
import com.maxqiu.iotlab.protocol.enums.ModbusDataType;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 用回环端口模拟四种读取响应，直接检查客户端发出的地址、功能码和数量。 */
class ModbusReaderTest {
    private static final HexFormat HEX = HexFormat.ofDelimiter(" ");
    private final ProtocolClientFactory factory = ModbusReader::new;

    @Test
    void readsBitsAndRegistersOnOneConnection() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
             ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            server.setSoTimeout(3000);
            Future<Void> simulator = executor.submit(() -> {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(3000);
                    exchange(socket, "01 00 07 00 01", "01 01 01");
                    exchange(socket, "02 00 08 00 01", "02 01 00");
                    exchange(socket, "03 00 09 00 01", "03 02 FF 9C");
                    exchange(socket, "04 00 0A 00 02", "04 04 00 00 41 CC");
                    exchange(socket, "03 00 0C 00 01", "83 02");
                }
                return null;
            });
            try (ProtocolClient reader = factory.open("127.0.0.1", server.getLocalPort(), 7, 2000)) {
                ModbusReadSpec coil = new ModbusReadSpec(FunctionCode.READ_COILS, 7, ModbusDataType.BOOL, null, null, null);
                ModbusReadSpec input = new ModbusReadSpec(FunctionCode.READ_DISCRETE_INPUTS, 8, ModbusDataType.BOOL, null, null, null);
                ModbusReadSpec holding = new ModbusReadSpec(FunctionCode.READ_HOLDING_REGISTERS, 9,
                        ModbusDataType.INT16, ModbusByteOrder.ABCD, new BigDecimal("0.1"), BigDecimal.ZERO);
                ModbusReadSpec registers = new ModbusReadSpec(FunctionCode.READ_INPUT_REGISTERS, 10,
                        ModbusDataType.FLOAT32, ModbusByteOrder.CDAB, BigDecimal.ONE, BigDecimal.ZERO);
                assertEquals(true, coil.decode(reader.read(coil)));
                assertEquals(false, input.decode(reader.read(input)));
                assertEquals(new BigDecimal("-10.0"), holding.decode(reader.read(holding)));
                assertEquals(new BigDecimal("25.5"), registers.decode(reader.read(registers)));
                ModbusReadSpec invalidAddress = new ModbusReadSpec(FunctionCode.READ_HOLDING_REGISTERS, 12,
                        ModbusDataType.UINT16, ModbusByteOrder.ABCD, BigDecimal.ONE, BigDecimal.ZERO);
                ProtocolException failure = assertThrows(ProtocolException.class, () -> reader.read(invalidAddress));
                assertEquals(ProtocolException.Kind.DEVICE_RESPONSE, failure.getKind());
                assertTrue(failure.getMessage().contains("FC03"));
                assertTrue(failure.getMessage().contains("0x02"));
                assertTrue(failure.getMessage().contains("非法数据地址"));
                assertTrue(failure.getMessage().contains("起始地址 12，数量 1"));
                assertInstanceOf(ModbusException.class, failure.getCause());
            }
            simulator.get();
        }
    }

    @Test
    void classifiesTimeoutWithoutLosingDriverCause() throws Exception {
        // 允许 TCP 握手但不发送任何响应，确保超时发生在读取阶段。
        try (ServerSocket silent = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
             ProtocolClient client = factory.open("127.0.0.1", silent.getLocalPort(), 7, 500)) {
            ModbusReadSpec coil = new ModbusReadSpec(FunctionCode.READ_COILS, 0, ModbusDataType.BOOL, null, null, null);
            ProtocolException failure = assertThrows(ProtocolException.class, () -> client.read(coil));
            assertEquals(ProtocolException.Kind.TIMEOUT, failure.getKind());
            assertInstanceOf(ModbusException.class, failure.getCause());
        }
    }

    private void exchange(Socket socket, String requestHex, String responseHex) throws IOException {
        DataInputStream input = new DataInputStream(socket.getInputStream());
        DataOutputStream output = new DataOutputStream(socket.getOutputStream());
        int transactionId = input.readUnsignedShort();
        assertEquals(0, input.readUnsignedShort(), "协议标识");
        assertEquals(6, input.readUnsignedShort(), "请求长度");
        assertEquals(7, input.readUnsignedByte(), "单元标识");
        assertArrayEquals(HEX.parseHex(requestHex), input.readNBytes(5));

        // 原样回送事务标识。MBAP 长度包括 Unit ID 和整个响应 PDU。
        byte[] response = HEX.parseHex(responseHex);
        output.writeShort(transactionId);
        output.writeShort(0);
        output.writeShort(1 + response.length);
        output.writeByte(7);
        output.write(response);
        output.flush();
    }

    @AfterAll
    static void releaseSharedResources() {
        ModbusReader.releaseSharedResources();
    }
}
