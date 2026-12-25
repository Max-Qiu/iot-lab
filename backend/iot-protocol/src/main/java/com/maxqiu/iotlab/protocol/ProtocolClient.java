package com.maxqiu.iotlab.protocol;

import com.maxqiu.iotlab.protocol.BatchReadPlanner.ReadBlock;

/**
 * 已连接到一台设备的只读客户端。调用方在同一连接上串行读取，负责在使用结束后关闭连接。
 * 当前支持 Modbus 的四种读取功能码，返回的字节保留设备线序，由点位规则负责解码。
 */
public interface ProtocolClient extends AutoCloseable {
    /** 驱动当前观察到的连接状态。返回 true 仍可能在下一次读写时断线。 */
    boolean isConnected();

    /** 按单点的数据类型确定读取数量，BOOL 请求一位。 */
    byte[] read(ModbusReadSpec spec) throws ProtocolException;

    /** 每个块发送一次请求，FC01、FC02 的响应保留按位打包的数据。 */
    byte[] read(ReadBlock block) throws ProtocolException;

    /** 只关闭本客户端的连接，其他设备仍可使用共享通信资源。 */
    @Override
    void close() throws ProtocolException;
}
