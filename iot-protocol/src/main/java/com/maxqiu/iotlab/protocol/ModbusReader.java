package com.maxqiu.iotlab.protocol;

import java.time.Duration;

import com.digitalpetri.modbus.client.ModbusClient.ModbusClientAutoCloseable;
import com.digitalpetri.modbus.client.ModbusTcpClient;
import com.digitalpetri.modbus.exceptions.ModbusException;
import com.digitalpetri.modbus.exceptions.ModbusExecutionException;
import com.digitalpetri.modbus.pdu.ReadCoilsRequest;
import com.digitalpetri.modbus.pdu.ReadDiscreteInputsRequest;
import com.digitalpetri.modbus.pdu.ReadHoldingRegistersRequest;
import com.digitalpetri.modbus.pdu.ReadInputRegistersRequest;
import com.digitalpetri.modbus.tcp.client.NettyTcpClientTransport;

/** 一次手动采集只建立一条连接，调用方用 try-with-resources 在整组点位读完后关闭。 */
public final class ModbusReader implements AutoCloseable {
    private final ModbusTcpClient client;
    private final ModbusClientAutoCloseable connection;
    private final int unitId;

    public ModbusReader(String host, int port, int unitId, int timeoutMs) throws ModbusExecutionException {
        this.unitId = unitId;
        Duration timeout = Duration.ofMillis(timeoutMs);
        NettyTcpClientTransport transport = NettyTcpClientTransport.create(config -> {
            config.setHostname(host);
            config.setPort(port);
            config.setConnectTimeout(timeout);
            config.setConnectPersistent(false);
            config.setReconnectLazy(true);
        });
        client = ModbusTcpClient.create(transport, config -> config.setRequestTimeout(timeout));
        connection = client.open();
    }

    /** 只返回响应的数据字节。位点位请求 1 位，数值点位请求 1 或 2 个寄存器。 */
    public byte[] read(ModbusReadSpec spec) throws ModbusException {
        int address = spec.address();
        int quantity = spec.type().getReadQuantity();
        return switch (spec.function()) {
            case READ_COILS -> client.readCoils(unitId, new ReadCoilsRequest(address, quantity)).coils();
            case READ_DISCRETE_INPUTS -> client.readDiscreteInputs(unitId,
                    new ReadDiscreteInputsRequest(address, quantity)).inputs();
            case READ_HOLDING_REGISTERS -> client.readHoldingRegisters(unitId,
                    new ReadHoldingRegistersRequest(address, quantity)).registers();
            case READ_INPUT_REGISTERS -> client.readInputRegisters(unitId,
                    new ReadInputRegistersRequest(address, quantity)).registers();
            default -> throw new IllegalArgumentException("仅读取 FC01 至 FC04");
        };
    }

    @Override
    public void close() throws ModbusExecutionException {
        connection.close();
    }
}
