package com.maxqiu.iotlab.server.service;

/**
 * 设备的连接参数、启用状态发生变化或设备已被删除，事务提交后释放旧连接。
 *
 * @param deviceId 受影响的设备主键
 */
record DeviceConnectionChanged(long deviceId) {
}
