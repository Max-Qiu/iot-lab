# 当前状态

第 1 周的 FC03 读取链路已通过验收。测试结果和报文日志见[第 1 周周报](week01-report.md)。

运行需要 JDK 25、Maven 和 Python 3.10+。以下命令均在仓库根目录执行。

## 启动 PyModbus 模拟器

首次运行时创建虚拟环境并安装依赖。

```powershell
python -m venv iot-simulator/.venv
& .\iot-simulator\.venv\Scripts\python.exe -m pip install -r .\iot-simulator\requirements.txt
```

启动模拟器后，服务监听 `127.0.0.1:1502`。按 `Ctrl+C` 停止。

```powershell
& .\iot-simulator\.venv\Scripts\python.exe .\iot-simulator\server.py
```

## 运行 Java Socket Demo

模拟器运行后，在另一个终端执行。

```powershell
mvn -pl week01-modbus-demo compile exec:java
```

## 运行 FC03 负面测试

测试使用临时回环端口，可独立运行。

```powershell
mvn -B test
```
