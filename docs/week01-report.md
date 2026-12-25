# 第 1 周复盘｜打通 Modbus TCP 读取链路

验收日期为 2026-12-05。实测环境使用 JDK 25.0.4、Maven 3.10.2、Python 3.14.10 和 PyModbus 3.16.3。

## 本周目标

用 Java Socket 向本地模拟设备发送一次 FC03 请求，从地址 `0` 读取两个保持寄存器。能从收发报文解释设备、地址、读取数量和异常响应，并将返回的原始值换算成 `220.5 V` 和 `5.23 A`。

## 已交付

- 初始化 Git 仓库和 Java 25 Maven 聚合项目。[后端父 POM](../backend/pom.xml)
- 建立本地 PyModbus 模拟器。Unit ID 为 `1`，监听 `127.0.0.1:1502`，提供地址 `0 = 2205`、`1 = 523` 两个只读寄存器。[模拟器](../simulator/server.py)
- 实现 Java Socket Demo，手写 FC03 请求组帧、收发日志、响应校验、寄存器解码和中文异常提示。[Java Demo](../backend/week01-modbus-demo/src/main/java/com/maxqiu/iotlab/demo/ModbusTcpDemo.java)
- 编写 4 项负面测试，覆盖响应 Unit ID 不匹配、读超时、非法寄存器和异常功能码不匹配。[测试代码](../backend/week01-modbus-demo/src/test/java/com/maxqiu/iotlab/demo/ModbusTcpDemoTest.java)
- 完成报文拆解笔记，记录请求、成功响应、异常响应、地址计算和读数换算。[报文笔记](ModbusTCP报文拆解.md)

## 验收证据

### 自动化测试

在仓库根目录执行 `mvn -f backend/pom.xml -B test`，使用临时回环端口运行负面测试。实测结果如下。

```text
Tests run: 4, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

### 正常联调

在仓库根目录启动 PyModbus。首次使用时先完成[环境准备](../README.md#环境准备)。

```powershell
& .\simulator\.venv\Scripts\python.exe .\simulator\server.py
```

保持模拟器运行，在另一个终端的仓库根目录执行 Java Demo。

```powershell
mvn -f backend/pom.xml -B -pl week01-modbus-demo compile exec:java
```

实测收发报文与换算结果如下。

```text
TX 00 01 00 00 00 06 01 03 00 00 00 02
RX 00 01 00 00 00 07 01 03 04 08 9D 02 0B
2205 -> 220.5 V
523 -> 5.23 A
```

### 异常案例与复现

从起始地址 `1` 连续读取 `2` 个寄存器，请求范围为 `1` 和 `2`。设备只配置了地址 `0` 和 `1`，因此返回 `83 02`。其中 `83` 表示 FC03 的异常响应，`02` 表示非法数据地址。

在仓库根目录执行以下命令，可以单独复现客户端处理该异常的过程。

```powershell
mvn -f backend/pom.xml -B -pl week01-modbus-demo '-Dtest=ModbusTcpDemoTest#reportsIllegalRegisterAddress' test
```

```text
TX 00 01 00 00 00 06 01 03 00 01 00 02
RX 00 01 00 00 00 03 01 83 02
Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
```

该测试确认客户端抛出 `IOException`，提示 `FC03 读取失败，异常码 0x02（非法寄存器地址）`。

## 本周复盘的三个概念

1. **MBAP 报头与拆帧。** `Length` 统计自身之后的字节数，包含 Unit ID 和 PDU。Java 先读满前 6 字节拿到长度，再读满后续内容。
2. **地址与寄存器解码。** 起始地址 `0` 加连续数量 `2` 覆盖地址 `0` 和 `1`。每个寄存器占两字节，高字节在前。点位定义给出整数类型、倍率和单位。
3. **协议异常与超时。** `83 02` 是设备发回的明确异常响应。读取超时表示客户端在等待时间内没能读满所需字节。

## Codex 协作与复核

Codex 结合现有报文逐字节讲解 MBAP、FC03、Unit ID 和换算过程，协助实现模拟器、Java Demo、负面测试和文档。关键结果已用收发日志和实际运行的 Maven 测试核验。

## 下周最重要的三件事

1. 定义设备、点位和采集任务的数据模型，编写 Flyway 迁移。
2. 按点位的数据类型、字序、倍率和偏移实现解码器，至少覆盖 15 个解码测试用例。
3. 实现设备和点位管理、连接测试 API，并验证更改点位配置后可以读取不同地址。
