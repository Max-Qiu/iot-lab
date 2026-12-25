# 协议实现决策

## 2026-12-24 · 第 6 周单寄存器写入

- [Modbus 应用协议第 6.6 节](modbusprotocolspecification.pdf)规定 FC06 正常响应回显请求地址和值。[Java 适配器](../backend/iot-protocol/src/main/java/com/maxqiu/iotlab/protocol/TemperatureSimulator.java)再用 FC03 读回同一地址，检查设定值是否一致。两步共用短连接，写入失败后不重发。采集使用的 `ProtocolClient` 继续只提供读取。
- 已核对项目依赖 digitalpetri 2.2.0 的源码。整数版 `WriteSingleRegisterRequest` 取低 16 位，所以在构造请求前校验范围，并用 `intValueExact()` 拒绝不可精确表示的温度。`ModbusResponseValidator` 校验回显地址和完整值字节，错误回显抛出 `ModbusMalformedResponseException`，按 `INVALID_RESPONSE` 处理。[回环报文测试](../backend/iot-protocol/src/test/java/com/maxqiu/iotlab/protocol/ModbusReaderTest.java)覆盖地址错误、值错误、额外字节、设备异常、读回不符和超时。
- PyModbus 3.16.3 的 `WriteSingleRegisterRequest.datastore_update` 先写入，再以相同功能码读寄存器生成回显。[模拟器](../simulator/week06_temperature.py)仅在回调携带写入值时检查设定范围并记录写入。共享数据区通过功能码限制阻止 FC05、FC16 等写入路径。[模拟器测试](../simulator/test_week06_temperature.py)使用独立回环端口验证拒绝后原值不变。
