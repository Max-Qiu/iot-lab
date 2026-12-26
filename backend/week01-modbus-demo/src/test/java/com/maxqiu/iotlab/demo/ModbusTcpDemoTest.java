package com.maxqiu.iotlab.demo;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.HexFormat;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** 在本机回环端口模拟设备响应，验证 FC03 客户端能区分不同类型的失败。 */
class ModbusTcpDemoTest {
    private static final HexFormat HEX = HexFormat.ofDelimiter(" ");

    // 使用独立的十六进制样例校验客户端请求，避免测试和客户端共用编码逻辑。
    private static final String READ_REGISTERS_0_AND_1 = "00 01 00 00 00 06 01 03 00 00 00 02";
    private static final String READ_REGISTERS_1_AND_2 = "00 01 00 00 00 06 01 03 00 01 00 02";

    // 测试服务端的等待时间长于客户端的读取超时，避免服务端先断开连接。
    private static final int PEER_TIMEOUT_MS = 5000;

    @Test
    void rejectsResponseWithWrongUnitId() throws Exception {
        // 请求的 Unit ID 为 1，响应的第 7 个字节改为 02，其余字段保持有效。
        withPeer(READ_REGISTERS_0_AND_1, "00 01 00 00 00 07 02 03 04 08 9D 02 0B", endpoint -> {
            IOException error = assertThrowsExactly(IOException.class,
                    () -> ModbusTcpDemo.readHoldingRegisters(endpoint, 1, 0, 2));
            assertEquals("响应单元标识（Unit ID）不匹配，预期 1，实际 2", error.getMessage());
        });
    }

    @Test
    void timesOutWhenPeerDoesNotRespond() throws Exception {
        withPeer(READ_REGISTERS_0_AND_1, null, endpoint -> {
            SocketTimeoutException error = assertThrowsExactly(SocketTimeoutException.class,
                    () -> ModbusTcpDemo.readHoldingRegisters(endpoint, 1, 0, 2));
            assertEquals("读取 MBAP 报头前 6 字节超时（等待时间上限 2000 毫秒）", error.getMessage());
            assertInstanceOf(SocketTimeoutException.class, error.getCause());
        });
    }

    @Test
    void reportsIllegalRegisterAddress() throws Exception {
        // 请求从地址 1 读两个寄存器，跨入未配置的地址 2，设备用 83 02 报错。
        withPeer(READ_REGISTERS_1_AND_2, "00 01 00 00 00 03 01 83 02", endpoint -> {
            IOException error = assertThrowsExactly(IOException.class,
                    () -> ModbusTcpDemo.readHoldingRegisters(endpoint, 1, 1, 2));
            assertEquals("FC03 读取失败，异常码 0x02（非法寄存器地址）", error.getMessage());
        });
    }

    @Test
    void rejectsExceptionResponseForAnotherFunction() throws Exception {
        // 84 02 属于 FC04 的异常响应。即使异常码相同，也不能作为本次 FC03 的结果处理。
        withPeer(READ_REGISTERS_0_AND_1, "00 01 00 00 00 03 01 84 02", endpoint -> {
            IOException error = assertThrowsExactly(IOException.class,
                    () -> ModbusTcpDemo.readHoldingRegisters(endpoint, 1, 0, 2));
            assertEquals("响应功能码不匹配，预期 0x03 或 0x83，实际 0x84", error.getMessage());
        });
    }

    /** 启动一个临时服务端处理一次请求。响应为 null 时，服务端保持连接并等待客户端超时。 */
    private static void withPeer(String requestHex, String responseHex, Consumer<InetSocketAddress> exercise)
            throws Exception {
        byte[] expectedRequest = HEX.parseHex(requestHex);
        // 端口 0 让操作系统分配空闲端口，因此测试可独立于固定监听 1502 的模拟器执行。
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
                ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            listener.setSoTimeout(PEER_TIMEOUT_MS);
            Future<Void> exchange = executor.submit(() -> {
                try (Socket connection = listener.accept()) {
                    connection.setSoTimeout(PEER_TIMEOUT_MS);
                    DataInputStream input = new DataInputStream(connection.getInputStream());
                    byte[] request = new byte[expectedRequest.length];
                    input.readFully(request);
                    assertArrayEquals(expectedRequest, request, "FC03 请求报文与预期不一致");

                    if (responseHex == null) {
                        // 保持连接直到客户端读超时并关闭，以区别读取超时和服务端提前断开。
                        assertEquals(-1, input.read());
                    } else {
                        connection.getOutputStream().write(HEX.parseHex(responseHex));
                    }
                }
                return null;
            });

            exercise.accept((InetSocketAddress) listener.getLocalSocketAddress());
            // 等待服务端线程完成，将服务端的断言失败或 I/O 错误传回测试线程。
            exchange.get(PEER_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        }
    }
}
