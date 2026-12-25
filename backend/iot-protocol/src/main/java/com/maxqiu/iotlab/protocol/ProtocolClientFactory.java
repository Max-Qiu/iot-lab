package com.maxqiu.iotlab.protocol;

/** 按本次采集的设备配置建立连接，工厂本身不保存连接或设备状态。 */
@FunctionalInterface
public interface ProtocolClientFactory {
    /**
     * 建连成功后才返回客户端，便于连接测试只验证握手。
     *
     * @param host 设备主机名或 IP 地址
     * @param port 设备端口，范围 1 至 65535
     * @param unitId 单元标识，范围 0 至 255
     * @param timeoutMs 连接及单次请求的超时时间，单位毫秒
     * @return 由调用方负责关闭的客户端
     */
    ProtocolClient open(String host, int port, int unitId, int timeoutMs) throws ProtocolException;
}
