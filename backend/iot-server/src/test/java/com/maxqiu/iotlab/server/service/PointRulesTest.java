package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;

import com.digitalpetri.modbus.FunctionCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.maxqiu.iotlab.protocol.ModbusReadSpec;
import com.maxqiu.iotlab.server.entity.IotPoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 直接构造数据库实体，验证绕过 HTTP 校验的配置也能在发起请求前被识别。 */
class PointRulesTest {
    private IotPoint number() {
        IotPoint point = new IotPoint();
        point.setFunctionCode(3);
        point.setDataType("UINT16");
        point.setRegisterAddress(0);
        point.setByteOrder("ABCD");
        point.setScaleFactor(new BigDecimal("0.1"));
        point.setValueOffset(BigDecimal.ONE);
        return point;
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void acceptsBitInputs(int code) {
        IotPoint point = new IotPoint();
        point.setFunctionCode(code);
        point.setRegisterAddress(65535);
        point.setDataType("BOOL");
        ModbusReadSpec spec = PointRules.readSpec(point);
        assertThat(spec.function()).isEqualTo(FunctionCode.from(code).orElseThrow());
        assertThat(spec.decode(new byte[]{1})).isEqualTo(true);

        point.setScaleFactor(BigDecimal.ONE);
        assertThatThrownBy(() -> PointRules.readSpec(point))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @CsvSource({"3, UINT16, ABCD, 1", "4, INT16, ABCD, 1", "3, UINT32, CDAB, 2", "4, FLOAT32, BADC, 2"})
    void derivesReadQuantity(int code, String type, String order, int quantity) {
        IotPoint point = number();
        point.setFunctionCode(code);
        point.setDataType(type);
        point.setByteOrder(order);
        ModbusReadSpec spec = PointRules.readSpec(point);
        assertThat(spec.type().getReadQuantity()).isEqualTo(quantity);
        assertThat(spec.function()).isEqualTo(FunctionCode.from(code).orElseThrow());
    }

    @Test
    void appliesScaleAndOffset() {
        ModbusReadSpec spec = PointRules.readSpec(number());
        assertThat(spec.decode(new byte[]{8, (byte) 0x9D})).isEqualTo(new BigDecimal("221.5"));
    }

    @ParameterizedTest
    @CsvSource({"1, UINT16, ABCD, 0", "2, FLOAT32, ABCD, 0", "3, BOOL, ABCD, 0", "4, BOOL, ABCD, 0",
            "3, INT16, DCBA, 0", "3, UINT32, ABCD, 65535", "4, FLOAT32, ABCD, -1",
            "3, UINT16, ABCD, 65536", "3, UINT16, XXXX, 0", "3, INT32, ABCD, 0", "5, UINT16, ABCD, 0",
            "99, UINT16, ABCD, 0"})
    void rejectsIncompatibleSettings(int code, String type, String order, int address) {
        IotPoint point = number();
        point.setFunctionCode(code);
        point.setDataType(type);
        point.setByteOrder(order);
        point.setRegisterAddress(address);
        assertThatThrownBy(() -> PointRules.readSpec(point)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsMissingScaleAndWritableInput() {
        IotPoint missingScale = number();
        missingScale.setScaleFactor(null);
        assertThatThrownBy(() -> PointRules.readSpec(missingScale))
                .isInstanceOf(IllegalArgumentException.class);

        IotPoint writableInput = number();
        writableInput.setFunctionCode(4);
        writableInput.setWritable((byte) 1);
        assertThatThrownBy(() -> PointRules.readSpec(writableInput))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
