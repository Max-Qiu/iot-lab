package com.maxqiu.iotlab.protocol;

import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.TimeoutException;

import com.digitalpetri.modbus.FunctionCode;
import com.digitalpetri.modbus.Modbus;
import com.digitalpetri.modbus.client.ModbusClient.ModbusClientAutoCloseable;
import com.digitalpetri.modbus.client.ModbusTcpClient;
import com.digitalpetri.modbus.exceptions.ModbusException;
import com.digitalpetri.modbus.exceptions.ModbusMalformedResponseException;
import com.digitalpetri.modbus.exceptions.ModbusResponseException;
import com.digitalpetri.modbus.exceptions.ModbusTimeoutException;
import com.digitalpetri.modbus.pdu.ReadCoilsRequest;
import com.digitalpetri.modbus.pdu.ReadDiscreteInputsRequest;
import com.digitalpetri.modbus.pdu.ReadHoldingRegistersRequest;
import com.digitalpetri.modbus.pdu.ReadInputRegistersRequest;
import com.digitalpetri.modbus.pdu.WriteSingleRegisterRequest;
import com.digitalpetri.modbus.tcp.Netty;
import com.digitalpetri.modbus.tcp.client.NettyTcpClientTransport;
import io.netty.channel.ConnectTimeoutException;

import com.maxqiu.iotlab.protocol.BatchReadPlanner.ReadBlock;
import com.maxqiu.iotlab.protocol.ProtocolException.Kind;

/** Modbus TCP 客户端。每个实例绑定一条连接和一个 Unit ID。 */
public final class ModbusReader implements ProtocolClient {
    private final NettyTcpClientTransport transport;
    private final ModbusTcpClient client;
    private final ModbusClientAutoCloseable connection;
    private final int unitId;

    public ModbusReader(String host, int port, int unitId, int timeoutMs) throws ProtocolException {
        this.unitId = unitId;
        Duration timeout = Duration.ofMillis(timeoutMs);
        transport = NettyTcpClientTransport.create(config -> {
            config.setHostname(host);
            config.setPort(port);
            config.setConnectTimeout(timeout);
            config.setConnectPersistent(false);
            config.setReconnectLazy(true);
        });
        client = ModbusTcpClient.create(transport, config -> config.setRequestTimeout(timeout));
        try {
            connection = client.open();
        } catch (ModbusException exception) {
            throw translate(exception, Kind.CONNECTION);
        }
    }

    @Override
    public boolean isConnected() {
        return transport.isConnected();
    }

    @Override
    public byte[] read(ModbusReadSpec spec) throws ProtocolException {
        return read(spec.function(), spec.address(), spec.type().getReadQuantity());
    }

    @Override
    public byte[] read(ReadBlock block) throws ProtocolException {
        return read(block.function(), block.address(), block.quantity());
    }

    private byte[] read(FunctionCode function, int address, int quantity) throws ProtocolException {
        try {
            return switch (function) {
                case READ_COILS -> client.readCoils(unitId, new ReadCoilsRequest(address, quantity)).coils();
                case READ_DISCRETE_INPUTS -> client.readDiscreteInputs(unitId,
                        new ReadDiscreteInputsRequest(address, quantity)).inputs();
                case READ_HOLDING_REGISTERS -> client.readHoldingRegisters(unitId,
                        new ReadHoldingRegistersRequest(address, quantity)).registers();
                case READ_INPUT_REGISTERS -> client.readInputRegisters(unitId,
                        new ReadInputRegistersRequest(address, quantity)).registers();
                default -> throw new IllegalArgumentException("仅读取 FC01 至 FC04");
            };
        } catch (ModbusException exception) {
            throw translate(exception, Kind.COMMUNICATION, "，起始地址 " + address + "，数量 " + quantity);
        }
    }

    /** 仅供协议包内的模拟器适配器使用。FC06 回显和 FC03 读回均匹配才返回，任何失败都不重发。 */
    byte[] writeSingleRegisterAndVerify(int address, int rawValue) throws ProtocolException {
        // 驱动的整数构造器只保留低 16 位，不能允许越界值在这里截断。
        if (address < 0 || address > 65535 || rawValue < 0 || rawValue > 65535) {
            throw new IllegalArgumentException("单寄存器地址和原始值必须在 0 至 65535 之间");
        }
        WriteSingleRegisterRequest request = new WriteSingleRegisterRequest(address, rawValue);
        try {
            // digitalpetri 2.2.0 的 ModbusResponseValidator 会逐字节校验回显值并核对地址。
            client.writeSingleRegister(unitId, request);
        } catch (ModbusException exception) {
            throw translate(exception, Kind.COMMUNICATION, "，FC06 写入地址 " + address);
        }
        byte[] actual;
        try {
            actual = read(FunctionCode.READ_HOLDING_REGISTERS, address, 1);
        } catch (ProtocolException exception) {
            throw new ProtocolException(exception.getKind(), "FC06 已回显，FC03 读回失败，写入结果待核实", exception, true);
        }
        if (!Arrays.equals(request.value(), actual)) {
            throw new ProtocolException(Kind.INVALID_RESPONSE, "FC03 读回值与 FC06 写入值不符", null, true);
        }
        return actual;
    }

    @Override
    public void close() throws ProtocolException {
        try {
            connection.close();
        } catch (ModbusException exception) {
            throw translate(exception, Kind.COMMUNICATION);
        }
    }

    /** 第三方客户端可能将超时或设备异常包装在执行异常中，分类时保留完整异常链。 */
    private static ProtocolException translate(ModbusException exception, Kind fallback) {
        return translate(exception, fallback, "");
    }

    private static ProtocolException translate(ModbusException exception, Kind fallback, String operation) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof ModbusMalformedResponseException) {
                return new ProtocolException(Kind.INVALID_RESPONSE, "Modbus 响应与请求不符" + operation, exception);
            }
            if (cause instanceof ModbusResponseException response) {
                String message = "设备异常响应，功能码 FC%02X，异常码 0x%02X"
                        .formatted(response.getFunctionCode() & 0x7F, response.getExceptionCode());
                if (response.getExceptionCode() == 0x02) {
                    message += "（非法数据地址）";
                }
                return new ProtocolException(Kind.DEVICE_RESPONSE, message + operation, exception);
            }
            if (cause instanceof ModbusTimeoutException || cause instanceof TimeoutException
                    || cause instanceof SocketTimeoutException || cause instanceof ConnectTimeoutException) {
                return new ProtocolException(Kind.TIMEOUT, "Modbus 连接或请求超时" + operation, exception);
            }
        }
        return new ProtocolException(fallback, "Modbus 连接或通信失败，请检查设备地址、端口和模拟器状态", exception);
    }

    /** 仅由应用在所有客户端关闭后统一释放共享线程和定时器。 */
    public static void releaseSharedResources() {
        Netty.releaseSharedResources();
        Modbus.releaseSharedResources();
    }
}
