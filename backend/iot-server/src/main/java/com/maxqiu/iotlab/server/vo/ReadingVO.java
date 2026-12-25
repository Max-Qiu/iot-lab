package com.maxqiu.iotlab.server.vo;

/**
 * 单个点位的采集结果。
 *
 * @param pointId 点位 ID
 * @param pointCode 设备内的点位编码
 * @param functionCode 读取功能码，范围 1 至 4
 * @param registerAddress 当前点位的零基起始地址
 * @param rawHex 点位数据字节，以空格分隔的大写十六进制字符串，例如 08 9D。批量读取的 BOOL 按位还原为 00 或 01
 * @param value 数值点位返回换算后的 JSON 数字，BOOL 点位返回 true 或 false
 * @param unit 工程单位，未配置时为 null
 */
public record ReadingVO(
        long pointId,
        String pointCode,
        int functionCode,
        int registerAddress,
        String rawHex,
        Object value,
        String unit) {
}
