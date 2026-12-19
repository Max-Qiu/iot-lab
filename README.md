# IoT-Lab

用 Java 和本地 PyModbus 模拟电表练习 Modbus TCP 通信。第 1 周用 Socket 读取原始报文，第 2 周通过 Spring Boot 从 MySQL 加载设备、点位和任务配置，再用 `modbus-tcp` 读取并解码。学习进度见[全周期学习计划](IoT_Lab_全周期学习计划.md)。

已经准备好数据库和模拟器时，可直接从[使用 Apifox 手动采集](#使用-apifox-手动采集)开始。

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

以下命令无需启动模拟器或 MySQL。常规构建跳过依赖外部环境的 `*IT` 测试。[ModbusReaderTest](iot-protocol/src/test/java/com/maxqiu/iotlab/protocol/ModbusReaderTest.java) 在本机临时端口验证 FC01 至 FC04 的请求和响应。

```powershell
# 构建所有模块、运行常规测试并打包
mvn -B -ntp verify

# 仅运行单点解码测试
mvn -B -ntp -pl iot-protocol "-Dtest=RegisterDecoderTest" test

# 仅运行第 1 周的 FC03 负面测试
mvn -B -pl week01-modbus-demo "-Dtest=ModbusTcpDemoTest" test
```

## 使用 Apifox 手动采集

1. 确认 MySQL 已导入 [week02.sql](sql/week02.sql)。数据源指向 `iot_lab` 库，使用其他开发库时可设置 `SPRING_DATASOURCE_URL`、`SPRING_DATASOURCE_USERNAME` 和 `SPRING_DATASOURCE_PASSWORD`。模拟器和 Java 服务运行在同一台机器上。
2. 按[读取模拟电表](#读取模拟电表)启动模拟器。项目未设置 `server.address`，接口尚未接入鉴权，本机联调时请将监听地址限定为 `127.0.0.1`。在 IDEA 的 `IotServerApplication` 运行配置中，将 `--server.address=127.0.0.1` 填入程序参数（Program arguments）后启动，或完成 Maven 打包后执行下面的命令。
3. 通过下面的 IDEA 插件步骤上传接口，或在 Apifox 中导入 [week02-openapi.yaml](docs/week02-openapi.yaml)。同一批接口选一种方式即可。将环境的前置 URL 设为 `http://127.0.0.1:8080`，路径已包含 `/api`。如果调整了服务端口，同步修改前置 URL。

```powershell
java -jar .\iot-server\target\iot-server-0.0.1-SNAPSHOT.jar --server.address=127.0.0.1
```

### 从 IDEA 上传到 Apifox

项目根目录的 [.apifox-helper.properties](.apifox-helper.properties) 配置解析规则。上传前在 Apifox Helper 中确认目标项目、模块和覆盖方式，已有接口时先检查是否会覆盖手工维护的示例。访问令牌只保存在本机插件设置中。

选择 [controller 包](iot-server/src/main/java/com/maxqiu/iotlab/server/controller) 中的三个 `Iot*Controller`，用 Apifox Helper 预览接口。方法 Javadoc 首行为接口名，`@folder` 指定目录。预期共 16 个接口，分别位于 `设备管理/设备`（6 个）、`设备管理/点位`（6 个）和 `采集管理/采集任务`（4 个）。

上传前检查 `POST /api/collect-tasks/{id}/execute` 的成功响应为数组，`value` 可以是数字或布尔值。若插件预览未完整展示 Java record 字段、条件必填说明、201/204 状态码或错误响应，可使用上面的 OpenAPI 文件导入。

### 先用已有配置验证通信

| 顺序 | 请求 | 预期结果 |
| --- | --- | --- |
| 1 | `GET /api/devices/1` | 设备编码 `METER_01`，端口 1502，Unit ID 为 1 |
| 2 | `GET /api/devices/1/points` | 点位 101 和 102，地址分别为 0 和 1 |
| 3 | `POST /api/devices/1/test-connection` | `connected` 为 true，只验证 TCP 握手 |
| 4 | `POST /api/points/101/read` | 读取单个点位，`rawHex` 为 `08 9D`，工程值为 220.5 V |
| 5 | `POST /api/collect-tasks/10/execute` | 一轮返回电压和电流，电流的 `rawHex` 为 `02 0B`，工程值为 5.23 A |

以上请求均无需填写请求体。也可以在 PowerShell 中直接核对一轮任务。

```powershell
Invoke-RestMethod -Method Post -Uri http://127.0.0.1:8080/api/collect-tasks/10/execute |
    Format-Table pointCode, registerAddress, rawHex, value, unit
```

### 只改配置，验证同一个点位可以读取不同地址

1. 用导入的示例请求 `POST /api/devices/1/points` 创建一个临时点位 `VOLTAGE_TEST`。记下响应中的 `id`，后续操作都使用这个新 ID，保留示例点位 101 和 102。
2. 调用 `POST /api/points/{id}/read`，核对地址 0 的结果为 220.5 V。
3. 调用 `PUT /api/points/{id}`，使用文件中的更新示例，将地址改为 1、比例改为 0.01、单位改为 A。PUT 完整替换点位，省略 `collectTaskId` 会解除原来的任务分配。
4. 再次试读相同 ID，应读到 5.23 A。无需重启服务。最后调用 `DELETE /api/points/{id}` 清理临时点位。

### 理解采集范围与失败响应

- 单点试读用于调试配置，允许未分配任务的点位，超时为 2000 ms。设备连接测试也使用 2000 ms 超时。
- [MeterReadService](iot-server/src/main/java/com/maxqiu/iotlab/server/service/MeterReadService.java) 每次执行任务重新查询设备和任务，只选择同时匹配设备 ID、任务 ID 且已启用的点位。使用任务的 `timeoutMs`，同一连接按地址逐点读取，遇到失败结束本轮。定时调度、重试和批量合并留到第 3 周。
- FC01、FC02 读取 BOOL，字节顺序、比例和偏移量都留空。FC03、FC04 读取数值，这三项都要填写。单寄存器用 ABCD，双寄存器按手册配置。详见[设备、点位与采集任务](docs/设备、点位与采集任务.md)。
- 400 表示请求或解码配置有误，404 表示记录不存在，409 表示编码重复、关联冲突、设备或任务停用、任务无可采集点位。502 表示通信、设备响应或解码失败，504 表示超时。地址 2 超出模拟电表范围，试读应返回 502 和设备异常码 `0x02`。

### 运行接口集成测试

[IotApiIT](iot-server/src/test/java/com/maxqiu/iotlab/server/IotApiIT.java) 通过 Spring MVC 调用实际 Service、MySQL 和模拟电表。请使用已导入示例数据的开发库并启动模拟器，无需另启 Web 服务。测试会创建临时记录并回滚，MySQL 自增序号可能前移。

```powershell
mvn -B -ntp -pl iot-server -am "-Dtest=IotDatabaseIT,IotApiIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```
