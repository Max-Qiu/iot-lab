package com.maxqiu.iotlab.protocol.enums;

import java.util.Objects;

/**
 * 单个 32 位点位在设备响应中的字节排列。A 到 D 表示目标值从最高到最低的四个字节。
 * 例如 CDAB 表示低字在前，两个寄存器内部仍各自保持高字节在前。
 */
public enum ModbusByteOrder {
    ABCD,
    CDAB,
    BADC,
    DCBA;

    /**
     * 将两个寄存器的数据还原为 ABCD 顺序，返回新数组，保留原始报文供后续核对。
     * 批量读取时应先切出当前点位的 4 个字节，单寄存器点位无需调用此方法。
     */
    public byte[] toAbcd(byte[] wireBytes) {
        Objects.requireNonNull(wireBytes, "寄存器数据不能为空");
        if (wireBytes.length != Integer.BYTES) {
            throw new IllegalArgumentException("32 位点位需要 4 个字节，实际收到 " + wireBytes.length + " 个");
        }

        return switch (this) {
            case ABCD -> wireBytes.clone();
            case CDAB -> new byte[]{wireBytes[2], wireBytes[3], wireBytes[0], wireBytes[1]};
            case BADC -> new byte[]{wireBytes[1], wireBytes[0], wireBytes[3], wireBytes[2]};
            case DCBA -> new byte[]{wireBytes[3], wireBytes[2], wireBytes[1], wireBytes[0]};
        };
    }
}
