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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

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
                ModbusReadSpec coil = new ModbusReadSpec(FunctionCode.READ_COILS, 7, ModbusDataType.BOOL, null, null,
                        null);
                ModbusReadSpec input = new ModbusReadSpec(FunctionCode.READ_DISCRETE_INPUTS, 8, ModbusDataType.BOOL,
                        null, null, null);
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
    void verifiesSingleRegisterInWireOrderOnTheSameConnection() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
                ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            server.setSoTimeout(3000);
            Future<Void> simulator = executor.submit(() -> {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(3000);
                    exchange(socket, "06 00 01 03 57", "06 00 01 03 57");
                    exchange(socket, "03 00 01 00 01", "03 02 03 57");
                }
                return null;
            });
            try (ModbusReader reader = new ModbusReader("127.0.0.1", server.getLocalPort(), 7, 2000)) {
                assertThrows(IllegalArgumentException.class, () -> reader.writeSingleRegisterAndVerify(1, 65536));
                assertThrows(IllegalArgumentException.class, () -> reader.writeSingleRegisterAndVerify(-1, 855));
                assertArrayEquals(HEX.parseHex("03 57"), reader.writeSingleRegisterAndVerify(1, 855));
            }
            simulator.get();
        }
    }

    @ParameterizedTest
    @CsvSource({"06 00 00 03 57, , INVALID_RESPONSE", "06 00 01 03 58, , INVALID_RESPONSE",
            "06 00 01 03 57 00, , INVALID_RESPONSE", "86 03, , DEVICE_RESPONSE",
            "06 00 01 03 57, 03 02 00 FA, INVALID_RESPONSE", "06 00 01 03 57, 83 02, DEVICE_RESPONSE"})
    void rejectsWrongEchoOrReadback(String echo, String readback, ProtocolException.Kind expected) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
                ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            server.setSoTimeout(3000);
            Future<Void> simulator = executor.submit(() -> {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(3000);
                    exchange(socket, "06 00 01 03 57", echo);
                    if (readback != null) {
                        exchange(socket, "03 00 01 00 01", readback);
                    }
                    assertEquals(-1, socket.getInputStream().read(), "校验失败后不再发送请求");
                }
                return null;
            });
            try (ModbusReader reader = new ModbusReader("127.0.0.1", server.getLocalPort(), 7, 2000)) {
                ProtocolException failure = assertThrows(ProtocolException.class,
                        () -> reader.writeSingleRegisterAndVerify(1, 855));
                assertEquals(expected, failure.getKind());
                assertEquals(readback != null, failure.isWriteAcknowledged());
                assertTrue(failure.getMessage().contains(readback == null ? "FC06" : "FC03"));
            }
            simulator.get();
        }
    }

    @Test
    void writeTimeoutDoesNotRetry() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
                ModbusReader reader = new ModbusReader("127.0.0.1", server.getLocalPort(), 7, 500);
                Socket socket = server.accept()) {
            socket.setSoTimeout(2000);
            ProtocolException failure = assertThrows(ProtocolException.class,
                    () -> reader.writeSingleRegisterAndVerify(1, 855));
            assertEquals(ProtocolException.Kind.TIMEOUT, failure.getKind());
            assertInstanceOf(ModbusException.class, failure.getCause());
            DataInputStream input = new DataInputStream(socket.getInputStream());
            input.readUnsignedShort();
            assertArrayEquals(HEX.parseHex("00 00 00 06 07 06 00 01 03 57"), input.readNBytes(10));
            assertEquals(0, input.available());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"9.9", "90.1", "10.01", "25.55", "-1", "6553.6"})
    void rejectsUnrepresentableTemperaturesBeforeConnecting(String target) {
        assertThrows(IllegalArgumentException.class,
                () -> TemperatureSimulator.writeAndVerify(new BigDecimal(target), 1000));
    }

    @Test
    void acceptsExactTenthsIncludingBoundaries() {
        assertEquals(100, TemperatureSimulator.encodeSetpoint(new BigDecimal("10")));
        assertEquals(855, TemperatureSimulator.encodeSetpoint(new BigDecimal("85.500")));
        assertEquals(900, TemperatureSimulator.encodeSetpoint(new BigDecimal("90.0")));
        assertThrows(IllegalArgumentException.class, () -> TemperatureSimulator.encodeSetpoint(null));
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
