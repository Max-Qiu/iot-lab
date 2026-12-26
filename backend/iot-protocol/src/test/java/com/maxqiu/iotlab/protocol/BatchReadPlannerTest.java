package com.maxqiu.iotlab.protocol;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import com.digitalpetri.modbus.FunctionCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.maxqiu.iotlab.protocol.BatchReadPlanner.Point;
import com.maxqiu.iotlab.protocol.BatchReadPlanner.ReadBlock;
import com.maxqiu.iotlab.protocol.enums.ModbusByteOrder;
import com.maxqiu.iotlab.protocol.enums.ModbusDataType;

import static com.digitalpetri.modbus.FunctionCode.READ_COILS;
import static com.digitalpetri.modbus.FunctionCode.READ_HOLDING_REGISTERS;
import static com.digitalpetri.modbus.FunctionCode.READ_INPUT_REGISTERS;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BatchReadPlannerTest {
    @Test
    void emptyInputNeedsNoRequest() {
        assertTrue(BatchReadPlanner.plan(List.of()).isEmpty());
    }

    @Test
    void separatesFunctionsAndGapsWithoutLosingInputIndexes() {
        List<ModbusReadSpec> specs = List.of(register(READ_HOLDING_REGISTERS, 12), register(READ_INPUT_REGISTERS, 10),
                register(READ_HOLDING_REGISTERS, 9), register(READ_HOLDING_REGISTERS, 10),
                register(READ_HOLDING_REGISTERS, 9));
        List<ReadBlock> blocks = BatchReadPlanner.plan(specs);
        assertEquals(3, blocks.size());
        assertBlock(blocks.get(0), READ_HOLDING_REGISTERS, 9, 2);
        assertEquals(List.of(2, 4, 3), blocks.get(0).points().stream().map(Point::index).toList());
        assertBlock(blocks.get(1), READ_HOLDING_REGISTERS, 12, 1);
        assertBlock(blocks.get(2), READ_INPUT_REGISTERS, 10, 1);
    }

    @Test
    void slicesOverlappingPointsAndDecodesDoubleRegisterAtLastAddress() throws ProtocolException {
        ModbusReadSpec energy = new ModbusReadSpec(READ_HOLDING_REGISTERS, 65534, ModbusDataType.UINT32,
                ModbusByteOrder.CDAB, new BigDecimal("0.01"), BigDecimal.ZERO);
        List<ReadBlock> blocks = BatchReadPlanner.plan(
                List.of(energy, register(READ_HOLDING_REGISTERS, 65533), register(READ_HOLDING_REGISTERS, 65535)));
        assertEquals(1, blocks.size());
        ReadBlock block = blocks.getFirst();
        assertBlock(block, READ_HOLDING_REGISTERS, 65533, 3);
        byte[] data = {0, 9, (byte) 0xE2, 0x40, 0, 1};
        assertEquals(new BigDecimal("1234.56"), energy.decode(block.extract(block.points().get(1), data)));
        assertArrayEquals(new byte[]{0, 1}, block.extract(block.points().getLast(), data));
    }

    @ParameterizedTest
    @EnumSource(value = FunctionCode.class, names = {"READ_HOLDING_REGISTERS", "READ_INPUT_REGISTERS"})
    void splitsAfter125Registers(FunctionCode function) {
        List<ModbusReadSpec> specs = new ArrayList<>();
        for (int address = 0; address < 126; address++) {
            specs.add(register(function, address));
        }
        List<ReadBlock> blocks = BatchReadPlanner.plan(specs);
        assertEquals(2, blocks.size());
        assertBlock(blocks.getFirst(), function, 0, 125);
        assertBlock(blocks.getLast(), function, 125, 1);
    }

    @Test
    void movesWholeFloatToNextBlockWhenOnlyOneRegisterFits() {
        List<ModbusReadSpec> specs = new ArrayList<>();
        for (int address = 0; address < 124; address++) {
            specs.add(register(READ_HOLDING_REGISTERS, address));
        }
        specs.add(new ModbusReadSpec(READ_HOLDING_REGISTERS, 124, ModbusDataType.FLOAT32, ModbusByteOrder.ABCD,
                BigDecimal.ONE, BigDecimal.ZERO));
        List<ReadBlock> blocks = BatchReadPlanner.plan(specs);
        assertEquals(2, blocks.size());
        assertBlock(blocks.getFirst(), READ_HOLDING_REGISTERS, 0, 124);
        assertBlock(blocks.getLast(), READ_HOLDING_REGISTERS, 124, 2);
    }

    @ParameterizedTest
    @EnumSource(value = FunctionCode.class, names = {"READ_COILS", "READ_DISCRETE_INPUTS"})
    void splitsAfter2000BitsAndUnpacksFromLowestBit(FunctionCode function) throws ProtocolException {
        List<ModbusReadSpec> specs = new ArrayList<>();
        for (int address = 15; address < 2016; address++) {
            specs.add(bit(function, address));
        }
        List<ReadBlock> blocks = BatchReadPlanner.plan(specs);
        assertEquals(2, blocks.size());
        ReadBlock first = blocks.getFirst();
        assertBlock(first, function, 15, 2000);
        assertBlock(blocks.getLast(), function, 2015, 1);
        byte[] data = new byte[250];
        data[0] = (byte) 0x80;
        data[1] = 0x02;
        assertArrayEquals(new byte[]{1}, first.extract(first.points().get(7), data));
        assertArrayEquals(new byte[]{0}, first.extract(first.points().get(8), data));
        assertArrayEquals(new byte[]{1}, first.extract(first.points().get(9), data));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2, 3, 5})
    void rejectsWrongRegisterResponseLengthBeforeReturningEvenFirstPoint(int byteCount) {
        ReadBlock block = BatchReadPlanner
                .plan(List.of(register(READ_HOLDING_REGISTERS, 0), register(READ_HOLDING_REGISTERS, 1))).getFirst();
        ProtocolException failure = assertThrows(ProtocolException.class,
                () -> block.extract(block.points().getFirst(), new byte[byteCount]));
        assertEquals(ProtocolException.Kind.INVALID_RESPONSE, failure.getKind());
    }

    @Test
    void expectsWholeByteForLastPartialGroupOfBits() throws ProtocolException {
        List<ModbusReadSpec> specs = new ArrayList<>();
        for (int address = 0; address < 9; address++) {
            specs.add(bit(READ_COILS, address));
        }
        ReadBlock block = BatchReadPlanner.plan(specs).getFirst();
        Point last = block.points().getLast();
        assertThrows(ProtocolException.class, () -> block.extract(last, new byte[1]));
        assertArrayEquals(new byte[]{1}, block.extract(last, new byte[]{0, 1}));
    }

    private static void assertBlock(ReadBlock block, FunctionCode function, int address, int quantity) {
        assertEquals(function, block.function());
        assertEquals(address, block.address());
        assertEquals(quantity, block.quantity());
    }

    private static ModbusReadSpec register(FunctionCode function, int address) {
        return new ModbusReadSpec(function, address, ModbusDataType.UINT16, ModbusByteOrder.ABCD, BigDecimal.ONE,
                BigDecimal.ZERO);
    }

    private static ModbusReadSpec bit(FunctionCode function, int address) {
        return new ModbusReadSpec(function, address, ModbusDataType.BOOL, null, null, null);
    }
}
