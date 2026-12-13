# IoT-Lab

用 Java 和本地 PyModbus 模拟电表练习 Modbus TCP 通信。可以运行原生 Socket 示例，也可以用 `modbus-tcp` 客户端读取同一台电表。学习进度见[全周期学习计划](IoT_Lab_全周期学习计划.md)。

## 环境准备

在仓库根目录使用 PowerShell 执行以下命令。Java 构建需要 JDK 25 和 Maven。运行模拟电表还需 Python 3.10 或更高版本，首次使用时创建虚拟环境并安装依赖。

```powershell
python -m venv iot-simulator/.venv
& .\iot-simulator\.venv\Scripts\python.exe -m pip install -r .\iot-simulator\requirements.txt
```

## 读取模拟电表

在第一个终端启动[模拟器](iot-simulator/server.py)，保持运行。它监听 `127.0.0.1:1502`，Unit ID 为 1。联调结束后按 `Ctrl+C` 停止。

```powershell
& .\iot-simulator\.venv\Scripts\python.exe .\iot-simulator\server.py
```

在第二个终端任选以下命令。两种方式都无需启动 Web 服务或 MySQL。

```powershell
# 第 1 周 · 原生 Socket 示例
mvn -pl week01-modbus-demo compile exec:java

# 第 2 周 · modbus-tcp 联调测试
mvn -B -ntp -pl iot-protocol "-Dtest=ModbusTcpMeterIT" test
```

正常读取时，地址 0 和 1 返回 `08 9D 02 0B`。[联调测试](iot-protocol/src/test/java/com/maxqiu/iotlab/protocol/ModbusTcpMeterIT.java)先核对原始字节，再分别换算为 220.5 V 和 5.23 A，并验证越界读取时的异常码 `02`。

## 单点解码

[RegisterDecoder](iot-protocol/src/main/java/com/maxqiu/iotlab/protocol/RegisterDecoder.java) 接收单个点位的数据字节。批量响应需要先按点位切分。数值点位用 `decodeNumber` 返回 `BigDecimal`，传入比例和偏移量时按 `解码值 × 比例 + 偏移量` 换算。单个线圈或离散输入用 `decodeBoolean` 读取数据字节的最低位。

| 类型 | 设备返回的字节 | 顺序 | 比例 | 偏移量 | 期望结果或失败原因 |
| --- | --- | --- | --- | --- | --- |
| UINT16 | `08 9D` | ABCD | 0.1 | 0 | 220.5 V |
| INT16 | `FF 9C` | ABCD | 0.1 | 0 | −10.0 ℃ |
| UINT32 | `E2 40 00 01` | CDAB | 0.01 | 0 | 1234.56 kWh |
| FLOAT32 | `00 00 41 CC` | CDAB | 1 | 0 | 25.5 |
| BOOL | `01` | — | — | — | `true` |
| UINT32 | `00 01` | ABCD | 1 | 0 | 只有 2 字节，缺少一个寄存器 |
| FLOAT32 | `7F C0 00 00` | ABCD | 1 | 0 | NaN，拒绝作为测量值 |

单寄存器统一用 ABCD 表示高字节在前。双寄存器的顺序以设备手册为准，顺序配错时仍可能得到合法数值。更多样例见[解码器单元测试](iot-protocol/src/test/java/com/maxqiu/iotlab/protocol/RegisterDecoderTest.java)。

## 数据库集成测试

[IotDatabaseIT](iot-server/src/test/java/com/maxqiu/iotlab/server/IotDatabaseIT.java) 通过 MyBatis-Plus 只读查询 MySQL。运行前确认 `iot-server` 的数据源指向 `iot_lab`，并已导入 [week02.sql](sql/week02.sql) 的示例数据。已有示例数据时无需重复插入。

在 IDEA 中直接运行测试类，或在仓库根目录执行以下命令。测试会加载 Spring 容器，无需另外启动 Web 服务或模拟电表。

```powershell
mvn -B -ntp -pl iot-server -am "-Dtest=IotDatabaseIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

确认输出包含 `IotDatabaseIT` 和 3 个通过的用例。测试分别核对设备 `METER_01` 的连接参数、任务 10 的采集策略，以及电压和电流的地址、比例与单位。如果修改过这些示例配置，断言会指出差异。

## 构建与常规测试

以下命令无需启动模拟器或 MySQL。常规构建不会运行 `ModbusTcpMeterIT` 和 `IotDatabaseIT`。

```powershell
# 构建所有模块、运行常规测试并打包
mvn -B -ntp verify

# 仅运行单点解码测试
mvn -B -ntp -pl iot-protocol "-Dtest=RegisterDecoderTest" test

# 仅运行第 1 周的 FC03 负面测试
mvn -B -pl week01-modbus-demo "-Dtest=ModbusTcpDemoTest" test
```

## 启动 Web 服务

完成打包后运行以下命令。实际端口见日志中的 `Tomcat started on port`。按 `Ctrl+C` 停止服务。

```powershell
java -jar .\iot-server\target\iot-server-0.0.1-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=0
```
