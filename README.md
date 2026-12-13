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

正常读取时，地址 0 和 1 返回 `08 9D 02 0B`。Socket 示例将其换算为 220.5 V 和 5.23 A。[联调测试](iot-protocol/src/test/java/com/maxqiu/iotlab/protocol/ModbusTcpMeterIT.java)核对原始字节，并验证越界读取时的异常码 `02`。

## 构建与常规测试

以下命令无需启动模拟器。常规构建不会运行上面的 `ModbusTcpMeterIT`。

```powershell
# 构建所有模块、运行常规测试并打包
mvn -B -ntp verify

# 仅运行第 1 周的 FC03 负面测试
mvn -B -pl week01-modbus-demo "-Dtest=ModbusTcpDemoTest" test
```
