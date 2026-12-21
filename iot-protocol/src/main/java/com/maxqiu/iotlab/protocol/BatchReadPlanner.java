package com.maxqiu.iotlab.protocol;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import com.digitalpetri.modbus.FunctionCode;

import com.maxqiu.iotlab.protocol.enums.ModbusDataType;

/** 为同一台设备的一轮采集规划连续读取块。不同功能码即使地址相同也属于不同数据区。 */
public final class BatchReadPlanner {
    private static final int MAX_REGISTERS = 125;
    private static final int MAX_BITS = 2000;

    private BatchReadPlanner() {
    }

    /** 每个输入点位只归属一个块。分组改变请求顺序，保留原下标以便恢复结果顺序。 */
    public static List<ReadBlock> plan(List<ModbusReadSpec> specs) {
        List<Point> sorted = new ArrayList<>(specs.size());
        for (ModbusReadSpec spec : specs) {
            sorted.add(new Point(sorted.size(), spec));
        }
        sorted.sort(Comparator.comparingInt((Point point) -> point.spec().function().getCode())
                .thenComparingInt(point -> point.spec().address()));

        List<ReadBlock> blocks = new ArrayList<>();
        int start = 0;
        while (start < sorted.size()) {
            ModbusReadSpec first = sorted.get(start).spec();
            int limit = first.type() == ModbusDataType.BOOL ? MAX_BITS : MAX_REGISTERS;
            // 使用左闭右开区间，最后一个合法地址 65535 对应的结束边界为 65536。
            int endExclusive = first.address() + first.type().getReadQuantity();
            int next = start + 1;
            while (next < sorted.size()) {
                ModbusReadSpec candidate = sorted.get(next).spec();
                if (candidate.function() != first.function() || candidate.address() > endExclusive) {
                    break;
                }
                int candidateEnd = candidate.address() + candidate.type().getReadQuantity();
                if (candidateEnd - first.address() > limit) {
                    // 不能拆开双寄存器点位，必要时允许下一块重读边界寄存器。
                    break;
                }
                endExclusive = Math.max(endExclusive, candidateEnd);
                next++;
            }
            blocks.add(new ReadBlock(first.function(), first.address(), endExclusive - first.address(),
                    sorted.subList(start, next)));
            start = next;
        }
        return List.copyOf(blocks);
    }

    /**
     * 读取块内的点位。同一地址可对应不同的倍率或解码方式。
     *
     * @param index 点位在输入列表中的零基下标
     * @param spec 该点位独立的读取和解码规则
     */
    public record Point(int index, ModbusReadSpec spec) {
    }

    /**
     * 一个读取块对应一条 Modbus 请求。
     *
     * @param function 块内共用的读取功能码
     * @param address 块的零基起始地址
     * @param quantity FC01、FC02 的位数或 FC03、FC04 的寄存器数
     * @param points 按地址排序的点位，包含地址重叠的点位
     */
    public record ReadBlock(FunctionCode function, int address, int quantity, List<Point> points) {
        public ReadBlock {
            points = List.copyOf(points);
        }

        /** 按点位地址切分响应，长度不符时拒绝整块，避免把截断的数据补零后当作有效值。 */
        public byte[] extract(Point point, byte[] data) throws ProtocolException {
            ModbusReadSpec spec = point.spec();
            int offset = spec.address() - address;
            if (spec.function() != function || offset < 0 || offset + spec.type().getReadQuantity() > quantity) {
                throw new IllegalArgumentException("点位不在当前读取块的地址范围内");
            }
            boolean bits = spec.type() == ModbusDataType.BOOL;
            int expectedBytes = bits ? (quantity + 7) / 8 : quantity * Short.BYTES;
            if (data.length != expectedBytes) {
                String message = "FC%02X 起始地址 %d 响应数据长度错误，预期 %d 字节，实际 %d 字节"
                        .formatted(function.getCode(), address, expectedBytes, data.length);
                throw new ProtocolException(ProtocolException.Kind.INVALID_RESPONSE, message, null);
            }
            if (bits) {
                // 首个地址对应首字节最低位，还原成单点解码器接受的 00 或 01。
                int bit = (data[offset / 8] >>> (offset % 8)) & 1;
                return new byte[]{(byte) bit};
            }
            int from = offset * Short.BYTES;
            return Arrays.copyOfRange(data, from, from + spec.type().getReadQuantity() * Short.BYTES);
        }
    }
}
