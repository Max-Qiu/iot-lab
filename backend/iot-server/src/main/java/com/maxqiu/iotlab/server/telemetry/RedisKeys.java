package com.maxqiu.iotlab.server.telemetry;

/** 业务键集中构建，设备 ID 和点位 ID 均沿用采集时的数据库主键。 */
public final class RedisKeys {
    private static final String DEVICE_PREFIX = "iot:device:";

    private RedisKeys() {
    }

    public static String deviceLatest(long deviceId) {
        return DEVICE_PREFIX + deviceId + ":latest";
    }
}
