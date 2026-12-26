# 第 2 周复盘｜用数据库配置驱动 Modbus 采集

**验收通过。** 2026-12-19，在同一个任务中保留点位 ID，只更新点位的地址、比例和单位，再次执行任务，读数从 **220.5 V** 变为 **5.23 A**。整个过程无需修改 Java 代码或重启服务。

## 本周目标

把第 1 周写在 Socket Demo 里的连接参数、寄存器地址和换算规则移到 MySQL。通过 REST 接口配置设备和点位，先试读单个点位，再手动执行一轮采集，用原始字节和工程值核对配置是否生效。

## 已交付

| 提交 | 交付内容 |
| --- | --- |
| `7b23ca0` | 整理 [Modbus 四类数据区](Modbus四类数据区.md)、[寄存器数据类型](Modbus寄存器数据类型.md)和[字顺序、比例与偏移](Modbus寄存器字顺序、比例与偏移.md)笔记。 |
| `0b3aba9`、`add5fbc` | 在 `iot-protocol` 接入 `modbus-tcp`，实现[单点解码器](../backend/iot-protocol/src/main/java/com/maxqiu/iotlab/protocol/RegisterDecoder.java)，支持 UINT16、INT16、UINT32、FLOAT32 和 BOOL。 |
| `426354f` | 在 `iot-server` 接入 Spring Boot 和 MyBatis-Plus。按[设备、点位与采集任务](设备、点位与采集任务.md)的关系建表，在 MySQL 开发库手动执行[示例脚本](../sql/archive/week02.sql)。 |
| `cf5f82c` | 完成设备和点位增删改查、连接测试、单点试读及任务查询、创建、删除和手动执行，提供 [OpenAPI 文件](week02-openapi.yaml)和 [Apifox 联调步骤](../README.md#使用-apifox-手动采集)。 |

## 验收证据

### 同一个点位改读另一个地址

[IotApiIT](../backend/iot-server/src/test/java/com/maxqiu/iotlab/server/IotApiIT.java) 的 `changesRegisterWithoutChangingJava` 用例创建临时设备、任务和点位 `TEST`，前后两次都调用 `POST /api/collect-tasks/{id}/execute`。两次读取均使用 FC03、UINT16、ABCD，偏移量为 0。

| 执行时机 | 零基地址 | 返回字节 | 原始值 × 比例 | 工程值 |
| --- | ---: | --- | --- | --- |
| 创建点位后 | 0 | `08 9D` | 2205 × 0.1 | 220.5 V |
| 更新同一点位后 | 1 | `02 0B` | 523 × 0.01 | 5.23 A |

两次执行之间用 `PUT /api/points/{id}` 完整更新点位，保留原来的 `collectTaskId`。省略它会解除任务分配。原始字节从 `08 9D` 变成 `02 0B`，说明请求确实读到了另一个寄存器。再用 523 乘以新比例，就能单独核对换算规则。

### 示例电表与接口联调

[IotDatabaseIT](../backend/iot-server/src/test/java/com/maxqiu/iotlab/server/IotDatabaseIT.java) 的 3 个只读用例核对了设备、任务和点位。示例设备 `METER_01` 连接 `127.0.0.1:1502`，Unit ID 为 1。手动执行任务 10 时，电压点位 101 和电流点位 102 在同一轮分别返回表中的两组读数。

第 2 周末（`cf5f82c`）的接口文档（`info.version: 1.0.0`）共列出 **16 个操作**，设备 6 个、点位 6 个、采集任务 4 个，均已通过 HTTP 联调。第 3 周在同一文件中增加了任务更新接口。

### 解码与异常复现

[RegisterDecoderTest](../backend/iot-protocol/src/test/java/com/maxqiu/iotlab/protocol/RegisterDecoderTest.java) 的 50 个用例覆盖符号位、数值边界、四种字节排列、比例与偏移、布尔位、非有限浮点数和长度错误。[ModbusTcpMeterIT](../backend/iot-protocol/src/test/java/com/maxqiu/iotlab/protocol/ModbusTcpMeterIT.java) 的 2 个用例分别验证正常读取和越界响应。

| 场景 | 复现方式 | 预期结果 |
| --- | --- | --- |
| 功能码与类型不匹配 | 把 FC03 点位配置成 BOOL | HTTP 400，拒绝保存 |
| 任务没有可采集点位 | 停用任务下唯一的点位，再手动执行 | HTTP 409 |
| 地址越界 | 单点试读模拟电表的地址 2 | 设备返回 `83 02`，接口返回 HTTP 502，消息包含 `0x02` |
| 已连接但无响应 | 测试端口接受 TCP 连接后保持静默，任务超时设为 250 ms | HTTP 504 |

## 如何复现

按 [README](../README.md#读取模拟电表) 启动模拟器，在另一个终端的仓库根目录执行解码和模拟电表测试。这一步无需数据库。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-protocol "-Dtest=RegisterDecoderTest,ModbusTcpMeterIT" test
```

2026-12-21 补录时复跑结果如下。

```text
Tests run: 52, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

再确认数据源指向已导入示例数据的 MySQL 开发库，执行数据库和接口测试。无需另启 Web 服务。接口测试会回滚临时数据，MySQL 自增序号仍可能前移。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=IotDatabaseIT,IotApiIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

## 本周复盘的三个概念

1. **设备、任务和点位的关系。** 设备决定连接目标，任务保存采集策略，点位定义读取和解码规则。任务只选取设备 ID 和任务 ID 都匹配的启用点位。未分配任务的点位仍可单独试读。
2. **连接成功与读取成功。** 连接测试只验证 TCP 握手。要确认 Unit ID、功能码和地址有效，还要发出实际读取请求。设备明确回复非法地址和设备一直静默时，排查方向不同。
3. **解码顺序。** 先按设备字序还原字节，再按数据类型解释，最后乘比例、加偏移。例如 `FF FF` 按 INT16 解码为 −1，按 UINT16 解码为 65535。

## 排错案例｜字序配错仍能读到数值

测试 `showsEffectOfWrongWordOrder` 用同一组字节 `E2 40 00 01` 复现了这个问题。按 CDAB 交换两个寄存器后得到 `00 01 E2 40`，解码为 123456。误用 ABCD 会得到 3795845121。两个结果都在 UINT32 范围内，范围校验无法发现错误。联调时应保留原始字节，用设备手册和已知读数复核字序。

## Codex 协作与复核

按学习计划分阶段整理解码样例、实现协议与服务模块、核对接口结果。补录时对照第 2 周末的提交核查接口和采集行为，复跑了解码与模拟电表测试。数据库和 HTTP 联调结果沿用[学习计划中的验收记录](../IoT_Lab_全周期学习计划.md#第-2-周设备模型与寄存器解码器)。实际学习时长未记录。

## 本周边界与下周最重要的三件事

本周先验证配置变更能否在下一次手动执行时生效。任务 10 已配置 1000 ms 周期、2000 ms 超时和 1 次额外重试，本周只使用超时参数。每轮建立一次连接，按地址逐点读取，遇到失败结束本轮。

1. 合并同一功能码下的连续地址，让电压和电流共用一条 FC03 请求。
2. 按设备复用连接，支持周期调度、运行中改频和同设备串行采集。
3. 加入失败重试和断线退避，用 5 台模拟电表连续采集 10 分钟，验证单台断线对其他设备的影响。后续结果见[第 3 周验收报告](week03-report.md)。
