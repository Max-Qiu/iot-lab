package com.maxqiu.iotlab.server.vo;

import java.math.BigDecimal;

import com.maxqiu.iotlab.server.entity.IotPoint;

/**
 * 设备点位配置。
 *
 * @param id 点位主键
 * @param deviceId 所属设备 ID
 * @param collectTaskId 采集任务 ID，留空表示仅手动试读
 * @param pointCode 点位编码
 * @param pointName 点位名称
 * @param functionCode 读取功能码，范围 1 至 4，例如 3 表示 FC03
 * @param registerAddress 零基起始地址，范围 0 至 65535，32 位点位最大为 65534
 * @param dataType 数据类型，BOOL、INT16、UINT16、UINT32 或 FLOAT32
 * @param byteOrder 字节顺序，BOOL 留空
 * @param scaleFactor 比例，BOOL 留空
 * @param valueOffset 偏移量，BOOL 留空
 * @param unit 工程单位，例如 V 或 A，可为空
 * @param enabled 是否启用，1 是，0 否
 * @param writable 是否允许写入，1 是，0 否
 */
public record IotPointVO(
        Long id,
        Long deviceId,
        Long collectTaskId,
        String pointCode,
        String pointName,
        Integer functionCode,
        Integer registerAddress,
        String dataType,
        String byteOrder,
        BigDecimal scaleFactor,
        BigDecimal valueOffset,
        String unit,
        Byte enabled,
        Byte writable) {
    public static IotPointVO from(IotPoint point) {
        return new IotPointVO(
                point.getId(),
                point.getDeviceId(),
                point.getCollectTaskId(),
                point.getPointCode(),
                point.getPointName(),
                point.getFunctionCode(),
                point.getRegisterAddress(),
                point.getDataType(),
                point.getByteOrder(),
                point.getScaleFactor(),
                point.getValueOffset(),
                point.getUnit(),
                point.getEnabled(),
                point.getWritable());
    }
}
