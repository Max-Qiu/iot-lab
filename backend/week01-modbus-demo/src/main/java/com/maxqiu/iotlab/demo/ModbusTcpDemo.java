package com.maxqiu.iotlab.demo;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.util.HexFormat;
import java.util.Locale;

/**
 * 使用原生 Socket 演示 Modbus TCP 的 FC03 读取过程。
 * 每次连接只发送一条请求，并打印收发报文，方便对照报文笔记或抓包结果。
 */
public final class ModbusTcpDemo {
    private static final int TIMEOUT_MS = 2000;
    private static final int TRANSACTION_ID = 1;
    private static final int PROTOCOL_ID = 0;
    private static final int READ_HOLDING_REGISTERS = 0x03;
    private static final int FC03_EXCEPTION_FUNCTION = READ_HOLDING_REGISTERS | 0x80;

    // MBAP 的前三个字段各占 2 字节，后续长度从 Unit ID 开始计数。
    private static final int MBAP_PREFIX_BYTES = 6;
    private static final int REQUEST_PAYLOAD_BYTES = 6; // Unit ID + 功能码 + 起始地址 + 数量
    private static final int NORMAL_PAYLOAD_PREFIX_BYTES = 3; // Unit ID + 功能码 + 数据字节数
    private static final int EXCEPTION_PAYLOAD_BYTES = 3; // Unit ID + 异常功能码 + 异常码

    private static final HexFormat HEX = HexFormat.ofDelimiter(" ").withUpperCase();

    public static void main(String[] args) throws IOException {
        InetSocketAddress simulator = new InetSocketAddress("127.0.0.1", 1502);

        // 发送 FC03 请求，读取模拟设备的保持寄存器。四个参数依次是服务端、Unit ID、起始地址、数量。
        // simulator 指向本地模拟器的 IP 和端口 127.0.0.1:1502。
        // 1 是目标设备的 Unit ID，对应 server.py 中的 SimDevice(id=1)。
        // 0 是起始协议地址。2 表示从这个地址开始读两个连续寄存器，所以读取地址 0 和 1。
        // int[] 按读取顺序保存原始值，数组下标是从起始地址算起的偏移。
        // 本例 registers[0] 对应地址 0 的 2205，registers[1] 对应地址 1 的 523。
        int[] registers = readHoldingRegisters(simulator, 1, 0, 2);

        // 点位约定地址 0 以 0.1 V 为单位，地址 1 以 0.01 A 为单位。
        System.out.printf(Locale.ROOT, "电压原始值 %d，换算后为 %.1f V%n", registers[0], registers[0] / 10.0);
        System.out.printf(Locale.ROOT, "电流原始值 %d，换算后为 %.2f A%n", registers[1], registers[1] / 100.0);
    }

    /**
     * 读取连续的保持寄存器，按地址顺序返回 0～65535 的原始值。
     *
     * @param server Modbus TCP 服务端地址和端口
     * @param unitId MBAP 中的设备标识，占一个字节
     * @param address 从 0 开始的协议地址
     * @param quantity 连续读取的寄存器数量，范围为 1～125
     * @throws IllegalArgumentException 请求参数超出协议范围
     * @throws IOException 通信失败、响应无效或设备返回协议异常
     */
    static int[] readHoldingRegisters(InetSocketAddress server, int unitId, int address, int quantity)
            throws IOException {
        if (unitId < 0 || unitId > 0xFF) {
            throw new IllegalArgumentException("单元标识（Unit ID）必须在 0～255 之间，实际值为 " + unitId);
        }
        if (quantity < 1 || quantity > 125) {
            throw new IllegalArgumentException("FC03 一次可读取 1～125 个寄存器，实际请求数量为 " + quantity);
        }
        // 限制整个读取区间。先扣除数量再比较，避免直接相加导致整数溢出。
        if (address < 0 || address > 0x10000 - quantity) {
            throw new IllegalArgumentException(
                    "寄存器地址范围必须在 0～65535 之间，起始地址为 %d，数量为 %d".formatted(address, quantity));
        }

        // 注释里的十六进制字节以 main() 的参数为例，Unit ID 为 1，起始地址为 0，读取数量为 2。
        // putShort 写入 2 字节，ByteBuffer 默认高字节在前。put 写入 1 字节。
        // 从报文开头到 Length 字段末尾共 6 字节，再加上 Length 指定的 6 字节，整帧共 12 字节。
        byte[] request = ByteBuffer.allocate(MBAP_PREFIX_BYTES + REQUEST_PAYLOAD_BYTES)
                // MBAP 报头占第 0～6 字节。每条连接只有一次请求，事务 ID 可以固定为 1。
                .putShort((short) TRANSACTION_ID) // [0–1]  00 01，事务 ID，用于匹配请求和响应。
                .putShort((short) PROTOCOL_ID) // [2–3]  00 00，协议 ID 为 0，表示 Modbus。
                .putShort((short) REQUEST_PAYLOAD_BYTES) // [4–5]  00 06，后续为 1 字节 Unit ID 和 5 字节 PDU。
                .put((byte) unitId) // [6]    01，目标设备的 Unit ID，对应模拟器配置的 id=1。
                // PDU 从第 7 字节开始，由功能码和请求参数组成。
                .put((byte) READ_HOLDING_REGISTERS) // [7]    03，FC03 读取保持寄存器。
                .putShort((short) address) // [8–9]  00 00，起始协议地址为 0。
                .putShort((short) quantity) // [10–11] 00 02，连续读取 2 个寄存器，覆盖地址 0 和 1。
                .array(); // 取出组装好的字节数组，供后面的 Socket 写入。

        // 无论读取成功还是抛出异常，离开该代码块都会关闭连接及其输入输出流。
        try (Socket socket = new Socket()) {
            try {
                socket.connect(server, TIMEOUT_MS);
            } catch (SocketTimeoutException cause) {
                throw timeout("连接 Modbus 服务端 " + server, cause);
            } catch (IOException cause) {
                throw new IOException("无法连接 Modbus 服务端 " + server + "，请检查地址、端口和服务状态", cause);
            }

            // connect 的超时只管建连，读取响应需要单独设置 SO_TIMEOUT。
            socket.setSoTimeout(TIMEOUT_MS);
            // TX 日志以十六进制展示即将发送的请求，便于对照报文笔记。
            System.out.println("发送请求（TX） " + HEX.formatHex(request));
            // 把 request 的原始字节写入已连接的 Socket 输出流，通过 TCP 发给模拟器。
            socket.getOutputStream().write(request);
            // 从同一条连接的输入流读取模拟器的响应。
            return readResponse(new DataInputStream(socket.getInputStream()), unitId, quantity);
        } catch (SocketException cause) {
            throw new IOException("与 Modbus 服务端 " + server + " 通信失败", cause);
        }
    }

    /** 先读出 MBAP 的长度字段，再按该长度读取并校验响应数据。 */
    private static int[] readResponse(DataInputStream input, int unitId, int quantity) throws IOException {
        byte[] prefix = readFramePart(input, MBAP_PREFIX_BYTES, "MBAP 报头前 6 字节");
        ByteBuffer header = ByteBuffer.wrap(prefix);
        int transactionId = Short.toUnsignedInt(header.getShort());
        int protocolId = Short.toUnsignedInt(header.getShort());
        int length = Short.toUnsignedInt(header.getShort());

        // 在分配缓冲区之前校验 Length。FC03 的正常响应长度由请求数量决定，异常响应长度固定。
        int registerBytes = quantity * Short.BYTES;
        int normalLength = NORMAL_PAYLOAD_PREFIX_BYTES + registerBytes;
        if (length != normalLength && length != EXCEPTION_PAYLOAD_BYTES) {
            throw new IOException("FC03 响应的 MBAP 长度无效，预期 %d（正常）或 %d（异常）字节，实际 %d 字节"
                    .formatted(normalLength, EXCEPTION_PAYLOAD_BYTES, length));
        }
        byte[] payload = readFramePart(input, length, "Unit ID 和响应 PDU");
        System.out.println("接收响应（RX） " + HEX.formatHex(prefix) + " " + HEX.formatHex(payload));

        // 响应须与原请求的事务和设备对应，避免把其他报文的寄存器值交给上层。
        if (transactionId != TRANSACTION_ID) {
            throw new IOException("响应事务标识不匹配，预期 %d，实际 %d".formatted(TRANSACTION_ID, transactionId));
        }
        if (protocolId != PROTOCOL_ID) {
            throw new IOException("响应协议标识不匹配，预期 %d，实际 %d".formatted(PROTOCOL_ID, protocolId));
        }
        ByteBuffer response = ByteBuffer.wrap(payload);
        int responseUnitId = Byte.toUnsignedInt(response.get());
        if (responseUnitId != unitId) {
            throw new IOException("响应单元标识（Unit ID）不匹配，预期 %d，实际 %d".formatted(unitId, responseUnitId));
        }

        // 功能码最高位设为 1 表示异常响应。FC03 的 0x83 后面紧跟一个异常码。
        int functionCode = Byte.toUnsignedInt(response.get());
        if (functionCode == FC03_EXCEPTION_FUNCTION) {
            if (length != EXCEPTION_PAYLOAD_BYTES) {
                throw new IOException("FC03 异常响应长度无效，预期 %d 字节，实际 %d 字节"
                        .formatted(EXCEPTION_PAYLOAD_BYTES, length));
            }
            int exceptionCode = Byte.toUnsignedInt(response.get());
            String reason = switch (exceptionCode) {
                case 0x01 -> "非法功能码";
                case 0x02 -> "非法寄存器地址";
                case 0x03 -> "非法数据值";
                case 0x04 -> "服务端设备故障";
                default -> "未识别的设备异常";
            };
            throw new IOException("FC03 读取失败，异常码 0x%02X（%s）".formatted(exceptionCode, reason));
        }
        if (functionCode != READ_HOLDING_REGISTERS) {
            throw new IOException("响应功能码不匹配，预期 0x%02X 或 0x%02X，实际 0x%02X"
                    .formatted(READ_HOLDING_REGISTERS, FC03_EXCEPTION_FUNCTION, functionCode));
        }

        // Byte Count 既要等于请求数量乘 2，也要与实际剩余字节数一致。
        int byteCount = Byte.toUnsignedInt(response.get());
        int remainingBytes = response.remaining();
        if (byteCount != registerBytes || byteCount != remainingBytes) {
            throw new IOException("FC03 寄存器数据长度不匹配，预期 %d 字节，报文声明 %d 字节，实际 %d 字节"
                    .formatted(registerBytes, byteCount, remainingBytes));
        }

        // Java short 有符号。转换为无符号 int 可以保留 0x8000～0xFFFF 对应的原始值。
        int[] registers = new int[quantity];
        for (int index = 0; index < quantity; index++) {
            registers[index] = Short.toUnsignedInt(response.getShort());
        }
        return registers;
    }

    /** TCP 可以分段到达，使用 readFully 累计读取，直到凑够这一段需要的字节。 */
    private static byte[] readFramePart(DataInputStream input, int length, String part) throws IOException {
        byte[] bytes = new byte[length];
        try {
            input.readFully(bytes);
            return bytes;
        } catch (SocketTimeoutException cause) {
            throw timeout("读取 " + part, cause);
        } catch (EOFException cause) {
            EOFException error = new EOFException("服务端提前关闭连接，未完整收到 " + part);
            error.initCause(cause);
            throw error;
        } catch (IOException cause) {
            throw new IOException("读取 " + part + " 失败", cause);
        }
    }

    /** 保留超时异常类型供调用方判断，并把原始异常留作排错依据。 */
    private static SocketTimeoutException timeout(String operation, SocketTimeoutException cause) {
        SocketTimeoutException error = new SocketTimeoutException("%s超时（等待时间上限 %d 毫秒）".formatted(operation, TIMEOUT_MS));
        error.initCause(cause);
        return error;
    }
}
