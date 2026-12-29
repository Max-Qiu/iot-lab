---
title: Java 工业物联网全周期学习与项目实战计划
audience: 3年以上 Java 后端开发者
mode: 纯软件模拟，Codex 结对学习
version: 2.1
updated: 2026-12-29
---

# Java 工业物联网全周期学习与项目实战计划

**项目代号：IoT-Lab**
**适用对象：**3 年以上 Java 开发经验，希望转向工业物联网（IIoT）、Modbus 通信与设备采集开发的人。
**学习方式**采用纯软件模拟，先学协议再做平台，用测试验证实现。Codex 作为结对助手，协助讲解原理、修改代码和整理文档。
**周期**　16 周，每周 10–15 小时，预计共 160–240 小时。长时间稳定性测试可在后台运行。

| 阶段 | 周次 | 要解决的问题 | 阶段成果 |
| --- | --- | --- | --- |
| 一 · 本地采集与监控 | 1–4 | 如何按配置稳定读取设备并保存读数？ | Modbus TCP、动态调度、Redis 最新值、MySQL 历史 |
| 一 · 本地采集与监控 | 5–9 | 如何展示、告警、控制并验证稳定性？ | 本地可启动的平台、20 台设备长跑报告、演示脚本 |
| 二 · 网关与多协议接入 | 10–11 | 工厂断网期间如何继续采集并在恢复后补传？ | MQTT 通信、可独立运行的边缘网关、补传对账 |
| 二 · 网关与多协议接入 | 12–15 | 如何管理长期历史并接入不同协议的设备？ | 时序存储对比、OPC UA 订阅、Modbus RTU 模拟、多协议演示 |
| 最终交付 | 16 | 新环境如何复现直采与网关两种运行方式？ | Docker Compose、运行手册、集成测试、v0.1.0 发布包 |

**当前进度**　第 1–7 周已完成。第 3 周已实现[批量读取](README.md#批量读取)、[协议客户端抽象](README.md#协议客户端)、[长连接管理](README.md#长连接管理)、[动态采集调度](README.md#动态采集调度)、[失败重试与断线恢复](README.md#失败重试与断线恢复)和[点位样本与数据质量](README.md#点位样本与数据质量)，通过了[五台电表十分钟验收](docs/week03-report.md)。第 4 周已完成 [4.1 MySQL 历史存储](README.md#第-4-周点位历史存储)、[4.2 有界队列与异步批量写入](README.md#历史异步批量写入)、[4.3 Redis 最新值与新鲜度](README.md#redis-最新值与新鲜度)、[4.4 点位分钟统计](README.md#点位分钟统计)、[4.5 实时与历史查询接口](README.md#实时与历史查询接口)和 [4.6 SQL 与接口交叉验收](docs/week04-report.md)。第 5 周已完成 [5.1 前端初始化](README.md#第-5-周管理端)、[5.2 设备运行状态维护](README.md#设备运行状态)、[5.3 设备详情与点位最新值](README.md#设备详情与点位最新值)、[5.4 点位历史曲线](README.md#点位历史曲线)、[5.5 实时推送与断线重连](README.md#实时推送与断线重连)和 [5.6 五台电表联调验收](docs/week05-report.md)。第 6 周已完成 [6.1 告警与命令数据模型](README.md#第-6-周告警与命令数据模型)、[6.2 告警状态机](README.md#62-告警状态机)、[6.3 告警查询与人工确认](README.md#63-告警查询与人工确认)、[6.4 本机温控器与 FC06 写入](README.md#64-本机温控器与-fc06-写入)、[6.5 受控写入与命令审计](README.md#65-受控写入与命令审计)和 [6.6 告警与写入联调验收](docs/week06-report.md)。第 7 周已完成 [7.1 三相电表与点位初始化](README.md#71-三相电表与点位初始化)、[7.2 采集运行指标与统计脚本](README.md#72-采集运行指标与统计脚本)、[7.3 单台电表故障注入与隔离](README.md#73-单台电表故障注入与隔离)、[7.4 存储故障与恢复验证](README.md#74-存储故障与恢复验证)、[7.5 存储降级、有限重试与数据补偿](README.md#75-存储降级有限重试与数据补偿)、[7.6 24 小时长跑测试与复核](docs/week07-report.md)和 [7.7 资源与慢任务分析](docs/week07-analysis.md)。长跑的两项未通过检查已记录，下一步进入第 8 周协议深入与测试强化。部署与复现安排在第二阶段结束后的第 16 周。下文勾选项代表已验证的工作，其余内容为计划。

## 01｜学习目标、边界与验收

### 1.1 目标能力

1. 能读懂 Modbus TCP 的 MBAP、PDU、功能码、异常响应和寄存器寻址。
2. 能独立实现寄存器解码（有符号/无符号、32 位浮点、字节与字顺序、scale/offset）。
3. 能设计可配置的设备/点位模型，按设备与采集周期组织任务。
4. 能实现连接管理、超时、重试、批量合并读取、数据质量与在线状态。
5. 能将采集数据沉淀为实时状态、历史曲线、告警和审计记录。
6. 能与 Codex 结对完成学习和开发任务，并通过测试、官方文档和源码核验结果。
7. 能将同一套采集逻辑用于本地直采和 MQTT 网关上报，验证断网补传、去重和乱序处理。
8. 能比较关系库与时序库的写入和查询成本，按业务需求选择原始数据保留期与汇总粒度。
9. 能把 OPC UA 订阅和 Modbus RTU 轮询得到的读数转换为统一的点位样本。

### 1.2 实验边界

- 全程使用本地模拟器、虚拟串口或隔离容器网络。写入实验只针对白名单模拟点位。
- 初版不使用微服务、Kafka、Flink、Kubernetes，也不追求百万设备接入。
- 第一阶段只接入 Modbus TCP。第二阶段按周引入 MQTT、时序库、OPC UA 和 Modbus RTU，保留第一阶段独立运行方式。
- 库 API、Codex 协助编写的代码与性能数据均以实际验证结果为准。

### 1.3 第一阶段验收目标（第 9 周）

| 维度 | 最低验收条件 |
| --- | --- |
| 模拟设备 | 20 台逻辑设备可配置（可用多个端口或单服务多 Unit ID） |
| 点位数量 | 每台至少 20 个点位；覆盖 FC01、FC03、FC04 |
| 采样周期 | 按任务显式配置 1、2、5 秒，长跑基准用 5 秒。另做 200 ms 短时实验，报告实测偏差 |
| 类型解析 | UINT16、INT16、UINT32、FLOAT32、BOOL 均有单元测试 |
| 数据链路 | 模拟设备 → Modbus → Java → Redis/MySQL → Web 页面 |
| 稳定性 | 24 小时模拟运行；无不可恢复的任务停止；异常有记录 |
| 故障测试 | 断线、响应超时、异常码、非法地址、异常值至少 5 类 |
| 安全控制 | 只允许写白名单模拟点位；审计操作者、参数、结果 |
| 工程化 | 按 README 在本地启动，提供 API 文档、自动化测试、演示脚本和可重放样本 |

### 1.4 第二阶段验收目标（第 15 周）

| 维度 | 验收证据 |
| --- | --- |
| 网关链路 | 模拟设备 → 网关 → MQTT Broker → 平台 → 最新值、历史曲线。能按消息 ID 查到对应样本 |
| 故障恢复 | 在缓存容量内切断上行连接、重启网关、恢复连接，对账确认已持久化样本无遗漏、无重复，最新值不倒退 |
| 历史存储 | 用同一组样本和查询对比 MySQL 与一种时序库，记录写入、查询、空间占用及降采样误差 |
| 多协议 | Modbus TCP、OPC UA、Modbus RTU 各有一个模拟数据源，平台可按同一字段约定显示数值、质量和时间 |

### 1.5 最终交付验收目标（第 16 周）

在干净环境中按运行手册分别启动本地直采和边缘网关。用第 9 周保存的样本核对两条链路的历史记录、质量和时间，验证告警触发与恢复。记录所需的宿主机配置、启动命令和测试结果。

## 02｜学习地图与先修知识

| 层次 | 必会知识 | 本项目产物 |
| --- | --- | --- |
| 通信基础 | TCP、Socket、超时、十六进制、大小端 | Modbus 抓包记录和手写客户端 |
| 工业协议 | Unit ID、功能码、寄存器地址、异常响应 | 寄存器映射表与协议测试 |
| 网关上报 | MQTT Topic、QoS、会话、遗嘱、鉴权、离线缓存 | 网关发布端、平台订阅端、补传测试 |
| 其他设备接入 | OPC UA 节点与订阅、Modbus RTU 串口帧与 CRC | 两种协议适配器与模拟数据源 |
| 采集引擎 | 轮询、任务调度、合并读取、连接生命周期 | iot-collector 模块 |
| 数据层 | 元数据、最新值、历史值、质量码、降采样 | MySQL 表、Redis Key、历史查询、时序库对比报告 |
| 业务层 | 设备管理、告警状态机、命令审计 | REST API 和规则服务 |
| 可视化 | Vue、WebSocket、ECharts | 设备总览及实时/历史曲线 |
| 工程能力 | Docker、Testcontainers、JUnit、日志、指标 | 自动化验证和运行手册 |

**技术栈**　Java 25、Spring Boot 4.x、Maven、MyBatis-Plus、Lombok、MySQL 8、Redis 7、JUnit Jupiter、Testcontainers、Vue 3、ECharts、Docker Compose。Modbus 生产级 API 优先评估 digitalpetri/modbus（要求 Java 17+）。模拟端使用 PyModbus。[后端父 POM](backend/pom.xml) 声明 Java 和 Spring Boot 版本，服务模块通过 Spring Boot BOM 管理配套依赖，Python 依赖版本记录在 `simulator/requirements.txt`。

**协议与时间约定**　Modbus 使用 **0-based 协议地址**，不直接将手册中的 40001 等显示地址发入报文。UINT32/FLOAT32 的寄存器顺序显式配置。各协议统一输出 GOOD、BAD、STALE 质量状态，时间戳按 UTC 存储。

## 03｜目标架构与模块边界

```text
  Modbus TCP 轮询     OPC UA 订阅     Modbus RTU 轮询
      第 3 周           第 13 周          第 14 周
          \                |                /
             采集器与协议适配器（解码、质量判断）
                           ↓
                      PointSample
                    /             \
               本地直采        边缘网关 → MQTT Broker
                   |                       ↓
                   |                  平台订阅端
                    \                     /
                       平台遥测服务
                     /      |       \
              Redis 最新值  历史存储   告警规则
                     \      |       /
                    REST / WebSocket
                           ↓
                       Vue 3 页面
```

**运行方式**　每台设备只指定一个采集端。第 3 周先让采集器输出样本，第 4 周由本地遥测服务接收。第 11 周把采集器放入独立网关进程，平台订阅 MQTT 消息后调用同一遥测服务。平台停用该设备的直采任务，避免重复轮询。

**存储分工**　MySQL 持久化设备、任务、点位、告警和审计。Redis 提供最新状态。历史样本先批量写入 MySQL，第 12 周通过相同的读写接口对比一种时序库。采集周期、历史汇总窗口和页面刷新周期分别配置。

### 3.1 代码仓库建议

以下是目标职责划分。当前可先在 `iot-server` 内按包组织调度和业务逻辑，到网关需要复用时再提取模块。`iot-protocol` 保持独立，不依赖服务端实体或 Mapper。

```text
IoT-Lab/
├── backend/                     # Java 后端工程
│   ├── pom.xml                  # 依赖管理、插件、Java 版本
│   ├── week01-modbus-demo/      # 第 1 周 Socket 示例
│   ├── iot-protocol/            # 协议接口、Modbus TCP、解码、读取计划
│   ├── iot-server/              # Spring Boot、API、WebSocket
│   ├── iot-common/              # 规划中的值对象、枚举、通用异常
│   ├── iot-collector/           # 规划中的调度、会话、限流、失败恢复
│   ├── iot-business/            # 规划中的设备、点位、遥测、告警、控制
│   └── iot-gateway/             # 第 11 周，独立采集进程、MQTT 上报、缓存补传
├── frontend/                    # Vue 3 前端
├── simulator/                   # PyModbus 模拟设备与故障注入
├── sql/                         # 建表、升级和验收脚本
├── docs/                        # 设计决策、协议笔记、排错与周报
├── docker-compose.yml           # MySQL、Redis 等本地依赖
└── tests/                       # 端到端脚本、基准与场景数据
```

### 3.2 模块职责

1. **设备管理：**设备编码、类型、Host、Port、Unit ID、启用、连接测试、在线状态。
2. **点位管理：**功能码、零基地址、寄存器数量、类型、字节序、scale/offset、写权限。
3. **协议适配**　通过 `ProtocolClient` 统一单点和批量读取，由具体驱动处理 FC01 至 FC04。第 6 周单独实现受限写入。
4. **采集调度：**按周期轮询、每设备请求串行、跨设备有界并发、连接重建。
5. **数据管理：**最新值、采集时间、质量、历史批量写入、历史查询、保留策略。
6. **监控前端：**设备列表、点位实时表、趋势图、离线/异常提示。
7. **告警控制：**阈值、滞回恢复、抑制重复触发、命令审计与受限写入。
8. **可运维性：**结构化日志、运行指标、错误分类、配置迁移、稳定性测试。
9. **网关接入**　管理网关身份与设备归属，处理采集消息的校验、持久化确认、重放和去重。

## 04｜数据模型与 API 契约

### 4.1 核心关系表

| 表 | 关键字段 | 说明 |
| --- | --- | --- |
| iot_device | id、device_code、host、port、unit_id、status、last_seen_at | 一台逻辑设备 |
| iot_point | id、device_id、point_code、function_code、register_address、data_type、byte_order、scale_factor、writable | 设备点位 |
| iot_collect_task | id、device_id、interval_ms、timeout_ms、retry_count、enabled | 采集策略 |
| iot_point_history | sample_id、point_id、numeric_value、raw_value、quality、collected_at | 第 4 周新增，按稳定的样本 ID 去重 |
| iot_alarm_rule | point_id、operator、threshold_value、recovery_value、severity、last_evaluated_at | 告警规则与最近判定时间 |
| iot_alarm_event | rule_id、point_id、triggered_at、recovered_at、status、acknowledged_at、acknowledged_by | 告警状态与人工确认 |
| iot_device_command | request_id、device_id、point_id、target_value、requested_by、requested_at、status、response、completed_at | 受控写入与审计 |

**建模注意**　历史表按 `sample_id` 建唯一约束，按 `(point_id, collected_at)` 建查询索引。告警恢复与人工确认是不同事件，分别记录时间与状态。

### 4.2 Redis 状态示例

```text
iot:device:{id}:status      -> ONLINE/OFFLINE/UNKNOWN
iot:device:{id}:last_seen   -> 最近收到设备有效响应的时间（UTC）
iot:device:{id}:latest      -> Hash(pointId -> 最后有效值、最近尝试质量及各自时间)
iot:alarm:active:{deviceId} -> 当前激活告警集合
```

### 4.3 API 最小集合

```text
POST   /api/devices
GET    /api/devices
POST   /api/devices/{id}/test-connection
POST   /api/devices/{id}/points
POST   /api/collect-tasks
PUT    /api/collect-tasks/{id}
POST   /api/collect-tasks/{id}/execute
GET    /api/devices/{id}/latest
GET    /api/points/{id}/history?from=...&to=...&page=1&size=100
GET    /api/alarms
POST   /api/alarms/{id}/acknowledge
POST   /api/devices/{id}/commands
WS     /ws/telemetry
```

**API 设计约束：**控制接口需登录授权、服务器侧写入白名单、范围校验、幂等 request_id 和完整审计；仅读取页面不能有控制权限。只在隔离模拟环境进行写指令测试。

### 4.4 采集样本与 MQTT 消息约定（分阶段实现）

- 第 3 周定义 `PointSample`，包含 `sampleId`、`deviceId`、`pointId`、`value`、`raw`、`quality`、`collectedAt`。保留数值和布尔类型。失败时允许值为空，记录失败原因。采集时间用 UTC，保留毫秒。
- 第 4 周按样本 ID 幂等写入历史。最后有效值及其时间与最近一次尝试的质量分开记录。超时标记 BAD，超过按任务周期设定的新鲜度阈值后展示 STALE。
- 第 10 周约定 `iot/gateway/{gatewayCode}/telemetry` 上报一批样本，消息含 `schemaVersion`、`gatewayCode`、`messageId` 和 `samples`。重发保留原消息和样本 ID。平台核对网关身份与设备归属，单独记录接收时间。
- 第 11 周使用 `iot/gateway/{gatewayCode}/ack` 确认历史已持久化，`iot/gateway/{gatewayCode}/status` 报告网关连接状态。网关在线、设备可达、点位数据有效分别判断。

## 05｜16 周任务、产物与验收

**第一阶段 · 第 1–9 周**　先在本地打通一条从模拟设备到监控页面的完整链路。

### 第 1 周｜理解协议并打通第一条通信链路

**目标：**Java 主动轮询模拟器，正确读取 2 个 Holding Registers。

**知识点：**TCP 请求响应、MBAP Header、PDU、FC03、Unit ID、异常码、0-based 地址、Hex 表示。官方协议规定 FC03 单次读取 1–125 个保持寄存器。

**动手任务：**
- [x] 建立 Git 仓库、Maven 聚合项目、Java 25 环境、docs 目录。
- [x] 做一页 Modbus TCP 报文拆解笔记，包含请求、成功响应、异常响应。
- [x] 启动 127.0.0.1:1502 的本地模拟 Server，准备寄存器 0=2205、1=523。
- [x] 编写 Java Socket Demo：读取两个寄存器，解析出 220.5V、5.23A。
- [x] 编写 4 个负面测试：错误 Unit ID、超时、非法寄存器、异常功能码响应。

**可交付：**`backend/week01-modbus-demo/`、`docs/ModbusTCP报文拆解.md`、`docs/week01-report.md`。

**验收命令/证据：**`mvn -f backend/pom.xml test` 通过；日志出现原始报文 Hex 和换算值；保留失败日志与复现步骤。

**Codex 协作**　结合仓库里的 FC03 示例逐字节解释报文，补充代码注释和负面测试。用自己的话复述请求如何组装、发出，以及响应如何解析。

### 第 2 周｜设备模型与寄存器解码器

**目标：**从数据库配置设备、点位和数据类型，不再把寄存器地址写死。

**知识点：**Holding/Input/Coils 的区别，INT16/UINT16/UINT32/FLOAT32，寄存器字顺序、比例与偏移。

**动手任务：**
- [x] 新增 `iot-protocol` 和 `iot-server` 两个 Maven 模块，验证服务可独立启动。
- [x] 在[寄存器字顺序、比例与偏移](docs/Modbus寄存器字顺序、比例与偏移.md)中明确 `ABCD/CDAB/BADC/DCBA` 的含义。
- [x] 在 `iot-protocol` 引入 `modbus-tcp`，通过[模拟电表联调测试](backend/iot-protocol/src/test/java/com/maxqiu/iotlab/protocol/ModbusTcpMeterIT.java)核对 FC03 原始字节和非法地址异常。
- [x] 在协议模块定义数据类型、单点读取数量和字节顺序，用已知字节验证四种排列。
- [x] 编写 [RegisterDecoder](backend/iot-protocol/src/main/java/com/maxqiu/iotlab/protocol/RegisterDecoder.java)，支持 UINT16、INT16、UINT32、FLOAT32、BOOL，验证电表读数和倍率换算。
- [x] 用[解码器单元测试](backend/iot-protocol/src/test/java/com/maxqiu/iotlab/protocol/RegisterDecoderTest.java)覆盖符号扩展、边界值、NaN、无穷大、字节序和数据长度错误。
- [x] 设计[设备、点位与采集任务](docs/设备、点位与采集任务.md)的关联关系，在本地虚拟机的 MySQL 中手动执行[建表及示例数据脚本](sql/week02.sql)。
- [x] 在 `iot-server` 接入 MyBatis-Plus 和 Lombok，生成 `IotDevice`、`IotPoint`、`IotCollectTask` 实体及对应的 Mapper、Service 和 Controller 骨架。
- [x] 通过 [IotDatabaseIT](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/IotDatabaseIT.java) 的 3 个只读集成测试，核对 `METER_01` 的连接参数、任务 10 的采集策略和电压、电流点位的解码配置。
- [x] 实现 DTO 和业务校验，[点位校验规则](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/service/PointRules.java)复用第三方 `FunctionCode`，检查数据类型、字节顺序、地址范围和写权限。
- [x] [按数据库配置采集](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/service/MeterReadService.java)，验证电压 `08 9D` 对应 220.5 V，电流 `02 0B` 对应 5.23 A。
- [x] 实现设备和点位 CRUD、连接测试、单点试读及任务手动执行，提供 [OpenAPI 文件](docs/week02-openapi.yaml)和 [Apifox 联调步骤](README.md#使用-apifox-手动采集)。

**可交付**　手动执行的 SQL 脚本、OpenAPI 文件、寄存器解码器、测试用例。

**验收结果**　50 个解码测试通过。[接口集成测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/IotApiIT.java)保持任务和点位 ID 不变，更新点位地址和比例后重新执行任务，读取结果从 220.5 变为 5.23。另通过 HTTP 验证 OpenAPI 文件中的 16 个操作。

**Codex 协作**　分阶段编码，每次先解释本阶段的目标和验收条件，再实现、测试和复盘。解码器阶段先整理包含类型、输入寄存器、期望值和失败原因的测试用例表。

### 第 3 周｜采集引擎与连接生命周期

**目标**　把 [MeterReadService](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/service/MeterReadService.java) 的手动单轮采集扩展为 5 台设备按任务周期自动采集，支持运行中改频和断线恢复。

**知识点**　对比 `@Scheduled` 和编程式 `TaskScheduler`，理解 `ThreadPoolTaskScheduler`、JDK `ScheduledExecutorService` 与 `ScheduledFuture` 的关系。用耗时超过周期的例子比较固定频率、固定延迟和跳过过期轮次的效果。

**动手任务：**
- [x] 实现 [BatchReadPlanner](backend/iot-protocol/src/main/java/com/maxqiu/iotlab/protocol/BatchReadPlanner.java)。按功能码合并相邻或重叠地址，限制单次读取数量，按偏移切分响应。[规划器测试](backend/iot-protocol/src/test/java/com/maxqiu/iotlab/protocol/BatchReadPlannerTest.java)覆盖地址空洞、双寄存器、位打包和长度越界，[报文测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/MeterReadServiceTest.java)核对 FC03 合并、FC04 分组和返回顺序。
- [x] 抽象 [ProtocolClient](backend/iot-protocol/src/main/java/com/maxqiu/iotlab/protocol/ProtocolClient.java)，通过工厂注入 Modbus TCP 实现。[驱动测试](backend/iot-protocol/src/test/java/com/maxqiu/iotlab/protocol/ModbusReaderTest.java)验证四种功能码和异常分类，[服务测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/MeterReadServiceTest.java)验证握手、超时参数和异常关闭。
- [x] 由 [DeviceSessionManager](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/service/DeviceSessionManager.java) 按设备串行访问，跨轮复用连接。已验证中途断线后下轮重连，以及配置变更、停用、删除、事务回滚和关闭时的[连接生命周期](README.md#长连接管理)。
- [x] 用 [CollectionScheduler](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/service/CollectionScheduler.java) 启动加载符合条件的任务，按任务 ID 保存调度句柄。已补齐任务完整更新接口和 OpenAPI。[调度联调](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/CollectionSchedulerIT.java)覆盖事务提交、回滚、改频、启停和清理。
- [x] 调度线程只提交采集请求，网络读写交给有界工作池。手动和自动采集共用设备级串行控制。[调度测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/CollectionSchedulerTest.java)验证重复触发合并、慢周期任务保留、旧回调失效和工作池拒绝后的恢复。
- [x] 自动采集按任务的超时和重试次数执行，通信故障按设备做有上限的指数退避，非法地址单独报告。[调度测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/CollectionSchedulerTest.java)验证次数耗尽、跨轮退避和恢复后重置，[TCP 断线测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/MeterReadServiceTest.java)验证第二块读取中断后重新建连并完整重读。
- [x] 区分通信、协议、解码和点位配置错误，按点位生成 `GOOD` 或 `BAD` 样本。每轮只把最终结果交给 [PointSampleSink](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/telemetry/PointSampleSink.java)。[样本集成测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/PointSampleIT.java)用测试接收器核对任务 10 连续两轮的样本 ID、数值、原始字节、质量和时间。
- [x] 模拟 5 台设备运行 10 分钟，期间改频、断开并恢复一台设备。已记录每个任务的[逐次触发与执行时间](docs/week03/trace.csv)、[周期偏差、耗时、合并次数与队列深度](docs/week03/summary.csv)和[恢复过程](docs/week03-report.md)。

**可交付**　批量读取规划器、采集调度与会话服务、样本输出接口、更新后的 API 契约和运行报告。

**验收**　使用[现有电表示例](docs/设备、点位与采集任务.md)验证以下四个场景。

| 场景 | 可观察结果 |
| --- | --- |
| 任务 10 每秒读地址 0、1 | 每轮一次 FC03，解码为 220.5 V、5.23 A |
| 电流移入任务 11，周期先设 5 秒再改为 2 秒 | 无需重启，电压仍每秒采集，电流按新周期触发，旧周期停止 |
| 将单台模拟电表的采集周期临时调为 200 ms | 统计 60 秒内的实际采集次数、合并次数与周期偏差，解释与计划次数的差距 |
| 周期 1 秒、超时 2 秒、额外重试 1 次，注入掉线并手动触发 | 同设备最多一轮在执行，其余 4 台继续采集，恢复后无集中补跑。报告列出各设备的周期偏差 |

**200 ms 实测记录（2026-12-21）**　在本机 PyModbus 电表上保留任务 10 的 1 秒周期，另建临时任务及电压、电流点位，使用 PUT 将临时任务从 30 秒改为 200 ms。取首轮开始后 0.9 秒起的连续 60 秒 DEBUG 日志，按临时任务 ID 统计。计划 300 轮，开始和完成均为 300 轮，失败 0 轮，重复触发合并 0 次，均读到 220.5 V 和 5.23 A。299 个相邻开始间隔平均 199.96 ms，范围 183–216 ms。间隔相对 200 ms 的绝对偏差 P95 为 15 ms。临时任务和点位已删除。

**五台电表实测记录（2026-12-21）**　电流任务从 5 秒改为 2 秒，电压保持 1 秒。5 号表中断 89.484 秒，恢复监听后 7.518 秒取得有效读数，其余 4 台的每秒任务均完成 600 轮。未发现同设备会话重叠或恢复后集中补跑。详见[第 3 周验收报告](docs/week03-report.md)。

**Codex 协作**　梳理死锁、连接竞争、饥饿和队列积压等并发故障，再结合现有实现审查调度和连接管理。

### 第 4 周｜实时/历史数据与数据质量

**目标**　在 MySQL 和 Redis 正常运行的条件下，让自动采集的读数可查询，并能判断数据是否有效、是否过期。预计投入 9–11 小时。

**本周范围**　验证模拟设备断线和恢复。MySQL、Redis 故障降级、写入重试与补偿、队列积压和恢复测试安排在第 7 周。

**知识点：**Redis Hash、批量插入、UTC、数据质量 GOOD/BAD/STALE、历史查询索引。

**动手任务：**
- [x] 接入第 3 周的 `PointSampleSink`，定义[历史批量写入与按点位查询接口](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/telemetry/PointHistoryStore.java)，先用 MySQL 实现。[历史表](sql/week04.sql) `iot_point_history` 按 `sample_id` 去重，保留 UTC 毫秒采集时间。
- [x] 用[有界内存队列](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/telemetry/HistoryBatchWriter.java)接收历史样本，达到批量条数或等待时间上限时异步写入，正常关闭时尽量排空队列。
- [x] 单独封装 [Redis Hash 最新值更新逻辑](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/telemetry/RedisLatestValueStore.java)，按采集时间防止旧样本覆盖新读数。分开记录最后有效值及其时间、最近一次采集的质量及时间，查询时按任务周期判断是否过期。
- [x] 分开设计[采集、历史汇总和页面刷新周期](README.md#点位分钟统计)。第一阶段保留原始样本，用一组已知读数校验分钟最小值、最大值、平均值及有效样本数。
- [x] 提供设备最新值接口 `GET /api/devices/{id}/latest` 和点位历史接口 `GET /api/points/{id}/history`，历史查询支持时间范围和分页。见 [OpenAPI 契约](docs/week04-openapi.yaml)。
- [x] 用 SQL 与接口结果交叉验证排序、分页、时间边界、重复样本和迟到样本。见[验收用例](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/Week04AcceptanceIT.java)和[第 4 周复盘](docs/week04-report.md)。

**4.1 实测记录（2026-12-22）**　[历史存储集成测试](README.md#第-4-周点位历史存储)在 MySQL 8.4.2 上通过。本机模拟电表连续两轮各读到 220.5 V，样本 ID 不同。批内和跨批重发保留首条记录，迟到及同毫秒样本均可查，UTC 毫秒时间与 SQL 查询结果一致。

**4.2 实测记录（2026-12-22）**　[历史存储测试](README.md#历史存储测试)中，每轮采集一个点位，批量设为 2 条，凑批上限为 30 秒，8 秒内已从 MySQL 查到两条独立读数。另用模拟存储验证了不足一批时到期写入、连续入队不延长等待、队列满时丢弃余量、失败后继续消费、关闭时接收在途读数并排空，以及超时中断。

**4.3 实测记录（2026-12-22）**　在独立 Redis 7.0.15 实例上验证了乱序、并发、同毫秒重发和数值精度。[断线恢复测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/CollectionLatestIT.java)使用 400 ms 采集周期、300 ms 超时和 3000 ms 退避。超时后保留 220.5 V，查询质量从 GOOD 变为 BAD，最后有效值超过 2000 ms 后显示 STALE，恢复采集后回到 GOOD。MySQL 历史仅记录实际采集的 GOOD 和 BAD。

**4.4 实测记录（2026-12-22）**　[分钟统计集成测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/MinuteStatisticsIT.java)中，补入迟到的 218 V 并重发首条样本后，08:00 这一分钟的有效条数由 4 变为 5，最小值 218 V、最大值 226 V、平均值 222 V，与 MySQL 独立聚合一致。超时样本保留在明细中，08:01 整的读数归入下一分钟。另验证了跨日边界、同毫秒多条记录、空窗口与极端数值。

**4.5 实测记录（2026-12-22）**　[查询接口集成测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/TelemetryApiIT.java)通过 Spring MVC、MySQL 和独立 Redis 7 验证了无样本、首次失败、过期、迟到、恢复、布尔值和错误响应。历史查询支持带偏移量的时间范围，输出 UTC 毫秒，固定数据集内同毫秒样本翻页顺序稳定。两个接口的 [OpenAPI 文件](docs/week04-openapi.yaml)和成功响应示例均通过校验。

**4.6 实测记录（2026-12-22）**　[数据流验收](README.md#第-4-周数据流验收)共回放 10 次，MySQL 去重后保留 9 条，跨年窗口内 7 条。HTTP 逐页返回 2、2、2、1、0 条，样本 ID 和顺序与独立 SQL 一致。重复和迟到投递未改变最新值。模拟电表超时后保留 220.5 V，展示质量依次为 GOOD、BAD、STALE、GOOD。[验收日志](docs/week04/acceptance.log)记录了恢复及清理结果。

**已知限制**　队列满或写入失败时记录日志，存储异常不能让后续采集调度停止。本周允许丢失未写入的样本，进程崩溃时内存队列中的样本也可能丢失。

**可交付**　遥测服务、历史表建表 SQL、Redis 键名约定、实时与历史查询接口、数据流测试和验收记录。

**验收**

| 场景 | 可观察结果 |
| --- | --- |
| 连续自动采集 | MySQL 历史持续增加，设备最新值接口可查到 Redis 中各点位的最新读数 |
| 停止并恢复模拟器 | 采集失败后保留最后有效值及时间，阈值内显示 BAD，超过新鲜度阈值显示 STALE，再次成功采集后回到 GOOD |
| 重复写入同一 `sample_id` | 历史只保留一条记录 |
| 先写新样本，再写旧样本 | 两条历史都可查，最新读数及其时间不回退 |
| 按点位和时间范围分页查询 | 时间边界符合接口约定，同一毫秒的多条记录排序稳定，翻页无遗漏或重复 |
| 用已知读数复算分钟统计 | 最小值、最大值、平均值及有效样本数与预期一致，失败样本不计入统计 |

**Codex 协作**　准备含正常、失败、重复和迟到样本的测试数据，对照历史记录、最新值和分钟统计逐项验收。

### 第 5 周｜Vue 管理界面与实时监控

**目标：**能用页面看到设备运行与历史变化，而不是只能看日志。

**知识点：**Vue 3、Axios、WebSocket 生命周期、ECharts、前端异常提示。

**动手任务：**
- [x] 5.1 [前端初始化](frontend/)，设备和任务只读查询、搜索与刷新。
- [x] 5.2 [设备运行状态维护](README.md#设备运行状态)，设备列表显示通信状态、最近成功采集和有效响应时间、连续通信失败次数与原因。
- [x] 5.3 [设备详情与点位最新值](README.md#设备详情与点位最新值)，展示点位配置、有效值、质量、更新时间与最近尝试时间，支持搜索和按质量筛选。
- [x] 5.4 [点位历史曲线](README.md#点位历史曲线)，支持点位选择、时间范围、分段查询、曲线缩放和采集失败标记。
- [x] 5.5 [实时推送与断线重连](README.md#实时推送与断线重连)，设备总览与详情接收 WebSocket 快照，断线提示数据失效并自动重连。
- [x] 5.6 [五台电表联调验收](docs/week05-report.md)，验证十个点位实时更新、单设备故障隔离、历史曲线、浏览器断线重连和刷新只读行为。

**可交付：**`frontend/`、页面截图、接口联调记录。

**验收：**断线时明确提示数据失效；历史曲线正常展示；刷新页面不导致控制命令重复发出。

**Codex 协作**　按 OpenAPI 契约逐个实现页面或组件，结合实际接口响应核对字段。

### 第 6 周｜告警规则与安全写入

**目标：**模拟温度超限告警与受控修改一个模拟设定值。

**知识点：**阈值比较、滞回、状态机、告警去重、权限与审计、Modbus 写功能码。

**动手任务：**
- [x] 6.1 [告警与命令数据模型](README.md#第-6-周告警与命令数据模型)。创建[规则、事件和命令审计表](sql/week06.sql)，通过 [MySQL 集成测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/AlarmCommandModelIT.java)验证阈值方向、活动事件唯一性、确认与恢复独立记录、请求标识唯一性和审计字段约束。
- [x] 6.2 [告警状态机](README.md#62-告警状态机)接入自动采集，按 `>` 和 `<` 判断超限。已验证滞回边界、连续 100 次超限去重、迟到样本过滤、人工确认信息保留、并发交付及重启恢复。当前首个越界样本立即触发，未启用可选的持续时间判定。
- [x] 6.3 [告警查询与人工确认](README.md#63-告警查询与人工确认)。提供[分页查询和人工确认接口](docs/week06-openapi.yaml)，在[管理端](frontend/src/views/alarms.vue)独立筛选和展示告警状态与确认状态。已验证活动告警确认、恢复后补确认、同名重试和不同确认人并发提交。
- [x] 6.4 [本机温控器与 FC06 写入](README.md#64-本机温控器与-fc06-写入)。在回环端口验证单个设定值的 FC06 回显和 FC03 读回，覆盖越界、只读地址、错误回显、读回不符和超时不重发。实测温度升降期间只产生一条告警并正常恢复。
- [x] 6.5 [受控写入与命令审计](README.md#65-受控写入与命令审计)。[命令接口](docs/week06-openapi.yaml)校验操作者凭据、写权限、模拟器白名单、点位可写性和目标温度。按全局唯一的 `request_id` 登记和回查结果，记录发起人、目标值、响应及完成时间。[本机模拟器测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/DeviceCommandSimulatorIT.java)验证 12 个并发请求与后续重试只下发一次 FC06。
- [x] 6.6 [告警与写入联调验收](docs/week06-report.md)。[真实 HTTP 测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/Week06AcceptanceIT.java)验证越权、不可写、越界等 9 个命令在调用写入入口前被拒绝，12 个并发升温请求仅下发一次。连续 3 个超限样本只触发一条告警，达到恢复阈值后保留人工确认信息。

**可交付：**告警列表、事件状态转换测试、模拟写入审计。

**验收：**一次超限只产生一次活动告警；恢复有记录；没有被授权的写请求不会到达协议层。

**Codex 协作**　整理告警状态转换表，并用测试验证重复告警处理和模拟写入的授权边界。

### 第 7 周｜20 台设备与故障注入

**目标：**从功能正确过渡到稳定运行。

**知识点：**并发上限、背压、任务排队、日志关联、故障隔离、采集成功率。

**动手任务：**
- [x] 7.1 [三相电表与点位初始化](README.md#71-三相电表与点位初始化)。启动 [20 台只读模拟电表](simulator/week07_demo.py)，在[独立演示库](sql/demo/week07-demo.sql)配置 20 个任务和 400 个点位，每台按 5 秒周期读取 FC01、FC03、FC04。
- [x] 7.2 [采集运行指标与统计脚本](README.md#72-采集运行指标与统计脚本)。统计 `poll_success_rate`、`poll_latency_ms`、`queue_depth`、`device_online_count`，按设备和任务汇总，并输出 10 秒时间序列。
- [x] 7.3 [单台电表故障注入与隔离](README.md#73-单台电表故障注入与隔离)。用统一开关切换掉线、延时、异常码、脏值和间歇超时，通过[自动验收](simulator/week07_acceptance.py)核对每类故障影响的点位、恢复和其余设备的采集情况。
- [x] 7.4 [存储故障与恢复验证](README.md#74-存储故障与恢复验证)。分别中断专用后端的 Redis 和 MySQL 连接，单独阻塞历史批量写入。用[自动验收脚本](simulator/week07_storage.py)逐个核对样本 ID，区分未采到和已采到但未入库的样本。
- [x] 7.5 [存储降级、有限重试与数据补偿](README.md#75-存储降级有限重试与数据补偿)。Redis 写入失败后暂停并用新样本探测恢复，历史批次保留原 ID 有限重试。复测三类存储故障，对照关闭重试时的队列峰值、丢弃数、恢复耗时和最终入库条数。
- [x] 7.6 [24 小时长跑测试](README.md#76-24-小时长跑测试)。已生成[统计与复核报告](docs/week07-report.md)，核对两次故障恢复、其余 19 台电表的采集和 400 点历史条数，记录两项未通过的检查。
- [x] 7.7 [资源与慢任务分析](docs/week07-analysis.md)。复算 24 小时线程、内存、慢任务和历史表增长，补测连接数、取连接等待与重复触发合并。

**7.1 实测记录（2026-12-27）**　初始化脚本再次执行新增 0 行。[模拟器测试](simulator/test_week07_demo.py)两项通过。Java 自动采集后，[对账 SQL](sql/acceptance/week07-01.sql)显示 20 台设备全部在线，三种功能码分别覆盖 80、160、160 个点位。北京时间 21:24:09.500 至 21:25:09.500 的左闭右开窗口内，MySQL 每点 12 条，共 4,800 条 `GOOD`、0 条 `BAD`。Redis 14 号库有 20 个设备哈希，每个 20 个字段，逐台查询最新值接口的 400 个点位均为 `GOOD`。

**7.2 实测记录（2026-12-27）**　[指标日志](docs/week07/metrics.log)由[统计脚本](simulator/week07_report.py)离线复算。北京时间 21:30:03 至 21:31:03 的[正常基线](docs/week07/baseline/summary.csv)共 240 次尝试，20 台设备各成功 12 次，平均耗时 10.140 ms，P95 为 22.126 ms。历史队列观测峰值 200 条，工作池排队峰值 15 台，未记录丢弃或拒绝，在线数为 20。MySQL 同期 4,800 个独立样本均为 GOOD。

随后在 21:31:03 至 21:31:33 之间停止并重启整个模拟器。[三个 10 秒窗口](docs/week07/recovery/timeline.csv)的在线数依次为 20、0、20，成功次数为 40、0、40。40 次连接失败对应 MySQL 中 800 条 CONNECTION 类型的 BAD 样本，80 次成功对应 1,600 条 GOOD。此次短测只验证指标变化，单台设备故障隔离和 24 小时长跑仍待验收。

**7.3 实测记录（2026-12-27）**　对 3 号电表依次注入五类故障。[逐轮记录](docs/week07/faults/faults.csv)显示掉线影响 20 个点，额外延时 300 ms 时两轮仍成功。FC03 异常码 0x02 仅影响该块 8 个点，FC04 脏值只影响 A 相功率，两种情况下设备均在线。间歇超时的第 2、4 轮各有 8 点超时、8 点未读，已读的 4 个线圈仍有效。每次解除故障后首轮 20 点均恢复 GOOD。

其余 [19 台电表](docs/week07/faults/devices.csv)各成功 17 轮，共 323 轮。[MySQL 对账](docs/week07/faults/mysql.tsv)共 6,800 条独立样本，6,710 条 GOOD、90 条 BAD，异常均来自 3 号电表。每个点位均有 17 条样本，[运行汇总](docs/week07/faults/summary.csv)未记录工作池拒绝或历史样本丢弃。本次为短时隔离验证，24 小时长跑仍待验收。

**7.4 实测记录（2026-12-27）**　每种故障持续两轮。[分阶段统计](docs/week07/storage/summary.csv)显示 Redis 中断时 800 条历史全部入库，最新值接口返回 503，网络恢复后第 3 轮 400 个点位均更新。仅历史写入失败时 Redis 正常，历史队列观测峰值为 200 条，锁等待超时导致 4 批共 800 条被丢弃，恢复后仍未补写。MySQL 整库不可达时，40 次执行在查询任务配置时失败，800 个计划点位均未生成样本，最新值查询返回 500。两类 MySQL 故障解除后首轮新样本均正常入库。

含基线和恢复阶段，[逐样本清单](docs/week07/storage/samples.csv)共 4,000 个独立 ID，[对账 SQL](sql/acceptance/week07-04.sql)复核入库 3,200 条。测试使用 700 ms 取连接等待和 1 秒锁等待，结论限于本次故障条件。7.5 重点验证失败批次保留原 ID 后的有限重试及恢复对账。

**7.5 实测记录（2026-12-27）**　[关闭重试](docs/week07/retry/no-retry.csv)和[默认重试](docs/week07/retry/summary.csv)两次均生成 4,400 条。锁表约 10 秒，前者队列峰值 200 条，丢弃 800 条，最终入库 3,600 条。后者队列峰值 600 条，另有 200 条在写入线程中，首批第 4 次重试成功。解锁后 433 ms 查到全部 800 个积压 ID，[逐样本对账](docs/week07/retry/samples.csv)确认最终入库 4,400 条，无丢弃、无重复。

默认策略下，Redis 中断期间 800 条历史全部入库，恢复后 15,642 ms 观察到 400 点全部更新。MySQL 整库中断期间 800 次计划点位采集未生成样本，最新值接口返回 503，恢复后 830 ms 查到 400 点新样本。补偿仅覆盖内存中保留的历史数据。

**7.6 实测记录（2026-12-27 至 2026-12-28）**　[长跑脚本](simulator/week07_soak.py)预热后持续运行 86,400 秒。20 台电表共执行 345,514 次，345,506 次成功。3 号电表掉线和间歇超时解除后分别用时 2.629 秒和 2.605 秒恢复，两个故障窗口内其余 19 台各完成 6 次成功采集。[逐点对账](docs/week07/soak/points.csv)确认入库 6,910,280 条，其中 GOOD 6,910,132 条、BAD 148 条。历史队列观测峰值 320 条，丢弃 0 条。

[自动报告](docs/week07/soak/report.md)有 6 项通过、2 项需复核。全天少执行 86 次，1 次对应掉线退避，85 次集中在 MySQL 连接校验告警时段。另有一个完整的 10 秒采集空窗。详见[复核结论与时间线](docs/week07-report.md)。

**7.7 实测记录（2026-12-28）**　1,440 次采样中 Java 进程线程数为 70–78，工作集 354.3–400.2 MiB。全天采集 P99 为 6.629 ms，[28 次慢采集](docs/week07/analysis/slow.csv)达到 1 秒，其中 15 次达到 5 秒。历史表在长跑窗口增加 6,910,280 行，按当前平均行宽估算，30 天数据和索引约新增 46.5 GiB。

原长跑未连续采样连接数。另用同一份 JAR 暂停专用 MySQL 转发 19 秒，[线程快照](docs/week07/analysis/probe/threads.log)显示 5 个采集线程均等待借连接，[逐任务记录](docs/week07/analysis/probe/tasks.csv)显示 240 次触发合并了 55 次。该机制能复现缺口，原长跑的 85 次同期缺口和路由器升级之间仍缺少直接因果证据。

**可交付：**稳定性测试脚本、故障矩阵、测试报告。

**验收**　用长跑数据验证单台设备故障不影响其他设备，故障解除后采集能恢复，队列有界。分别说明三种存储故障对采集、最新值和历史写入的影响，恢复后按样本 ID 核对入库、补写和丢失情况。

**Codex 协作**　结合测试日志和指标排查问题，记录观察到的事实、排查假设和可执行的验证步骤。

### 第 8 周｜协议深入与测试强化

**目标：**理解 Modbus 不同设备实现差异与更难的现场问题。

**动手任务：**
- [ ] 对 FC01/02/03/04/05/06/16 建请求响应与边界用例。
- [ ] 研究不同手册的地址偏移、字序、无效寄存器区间。
- [ ] 对读取规划器增加不能跨越无效区段的策略。
- [ ] 测试服务端返回非预期长度、事务 ID 不一致、Unit ID 不一致。
- [ ] 输出《Modbus 常见采集坑位》清单与测试证据。

**验收：**读取计划不会越过设备配置的禁止地址区；异常报文被正确拒绝且不会污染数据。

### 第 9 周｜第一阶段复盘、作品集与技术表达

**目标：**把项目整理为可证明能力的技术作品。

**动手任务：**
- [ ] 录制 5–8 分钟演示：设备配置、批量采集、掉线恢复、告警。
- [ ] 撰写三篇技术笔记：Modbus 报文、批量读取优化、采集重试与数据质量。
- [ ] 输出一份“架构决策记录 ADR”：为什么单体、为什么有界并发、为什么 Redis 最新值。
- [ ] 准备 10 个工业物联网面试问答，自测并补证据。
- [ ] 保存一组可重放的电表样本，包含正常、异常和恢复过程。记录本地直采的读数、时间、质量与历史条数，作为第二阶段对照。

**验收：**有结构清晰的仓库、可复现演示、测试报告、原理说明与下一步路线图。

**第二阶段 · 第 10–15 周**　沿用同一组电表样本，先验证跨网络传输，再替换历史存储、扩展现场协议，最后联调。

### 第 10 周｜MQTT 发布订阅与消息契约

**目标**　用两个独立的 Java 客户端通过本地 EMQX 传递第 9 周保存的样本，能解释连接、订阅、消息投递和业务入库的区别。

**动手任务**
- [ ] 在隔离环境启动 Broker，分别配置网关与平台身份。记录协议、Broker 和 Java 客户端版本，按各自的 Topic 限制发布与订阅，验证 TLS 连接。
- [ ] 依照 4.4 节发布遥测并订阅解析，保存一条正常消息和一条字段缺失的消息作为测试样例。
- [ ] 对照 QoS 0、1、2 的投递语义，主实验用 QoS 1。观察掉线重连、重复投递、会话恢复与重新订阅，记录客户端日志。
- [ ] 用保留消息和遗嘱展示网关状态，比较正常退出与异常断开。遥测消息不设置保留标志。

**可交付**　EMQX 启动说明、Topic 权限表、消息样例、Java 发布与订阅测试。

**验收**　平台读出 220.5 V 和 5.23 A，采集时间与样本 ID 不变。另一网关冒用该 Topic 被拒绝，畸形消息有错误记录且后续合法消息仍可处理。

### 第 11 周｜边缘网关、断网缓存与补传

**目标**　将第 3 周的采集器作为独立网关运行，切断到平台的上行链路后仍能在现场采集。

**动手任务**
- [ ] 网关读取一份本地设备配置，复用会话、批量读取与解码逻辑。平台关闭对应设备的直采，订阅端复用第 4 周的遥测服务。
- [ ] 先将待发消息持久化到网关本地，再发送。为缓存设置容量上限、满载告警和明确的溢出处理策略。
- [ ] 平台在历史写入成功后返回业务确认。网关收到对应确认才清理缓存。确认丢失时按原 ID 重发，平台去重后再次确认。
- [ ] 断开 MQTT 上行 60 秒，保持模拟器运行，期间重启网关。恢复后限速补传，混入重复和乱序消息，验证实时读数与历史回填。

**可交付**　独立网关、平台订阅服务、断网复现实验、样本 ID 对账清单。

**验收**　未超过缓存容量时，网关已持久化的样本 ID 集合与平台最终入库集合一致，每个 ID 仅一条历史，补传结束后待确认数归零。重启期间未采到的时间段标为缺口，旧样本不触发当前告警。

### 第 12 周｜时序数据库、降采样与保留策略

**目标**　用实测数据判断何时值得把历史样本从 MySQL 迁到时序库。

**动手任务**
- [ ] 从 TDengine 和 Apache IoTDB 中选一种，为第 4 周的历史接口增加实现，复用相同的点位标识、质量码和 UTC 毫秒时间。
- [ ] 用相同数据集、硬件、批次和并发度对比 MySQL 与时序库。记录总样本数、每秒写入量、单点时间范围查询及分钟聚合的 P95 延迟、磁盘占用。
- [ ] 分别计算电压的分钟最小值、最大值、平均值及有效样本数。用短窗口模拟原始样本过期，验证汇总保留与迟到数据处理。
- [ ] 估算 20 台设备、每台 20 个点位、每秒采集一次时的日增量，对比保留原始样本和只保留分钟汇总的成本与信息损失。

**可交付**　可切换的历史存储实现、数据生成与查询脚本、选型记录和保留策略。

**验收**　核对相同时间范围内的点位、数量、时间边界及质量。用原始样本复算汇总并说明舍入误差，记录切换存储前后的查询结果与性能差异。

### 第 13 周｜OPC UA 节点浏览与数据订阅

**目标**　接入本地 OPC UA 模拟服务，比较订阅通知与 Modbus 主动轮询的差异。

**动手任务**
- [ ] 启动模拟服务，浏览地址空间，将一个数值节点和一个布尔节点映射到点位，记录命名空间、NodeId 和数据类型。
- [ ] 创建订阅和监控项，改变采样间隔与发布间隔，记录数据变化和通知到达时间。
- [ ] 将值、状态码和源时间映射为 `PointSample`，约定源时间缺失时的处理方式。模拟服务重启，检查订阅恢复。

**可交付**　节点映射表、Java 订阅适配器、通知与恢复测试。

**验收**　正常变化进入统一历史查询，异常状态不覆盖最后有效值。重连后继续接收通知，同一变化无重复订阅造成的重复记录。

### 第 14 周｜Modbus RTU 与虚拟串口

**目标**　通过虚拟串口对完成一次 RTU 采集，理解串口参数、帧边界与 RS-485 总线的关系。

**动手任务**
- [ ] 配置一对虚拟串口，分别接入模拟从站和 Java 客户端，记录站号、波特率、数据位、校验位和停止位。
- [ ] 对照同一 FC03 请求的 TCP 与 RTU 帧，标注站号、数据区、帧间隔与 CRC，复用寄存器解码器。
- [ ] 同一串口上的多个站号串行访问，注入 CRC 错误、错误站号和超时，验证错误隔离与后续恢复。

**可交付**　串口模拟步骤、报文对照表、RTU 适配器及异常用例。

**验收**　与 TCP 示例读取相同寄存器，得到 220.5 V、5.23 A。损坏的帧不会更新有效值。报告注明虚拟串口无法验证实际布线和电气干扰。

### 第 15 周｜多协议综合联调与故障验证

**目标**　在现有开发环境中联调本地直采与边缘网关，说明故障发生时数据如何流动。

**动手任务**
- [ ] 保留本地启动脚本，补充网关、Broker、时序库和模拟数据源的启动顺序，注明宿主机虚拟串口的准备步骤。
- [ ] 接入 Modbus TCP、OPC UA、Modbus RTU 三种模拟数据源，统一展示点位最新值、质量和历史曲线。
- [ ] 分别中断单个设备、网关上行和历史库，记录受影响点位、队列峰值、恢复耗时和补传结果。复测第一阶段的告警与受控写入。
- [ ] 汇总第 7、11、12 周数据，更新架构图、运行手册、测试报告和演示脚本，列出仍需实机验证的限制。

**可交付**　本地联调步骤、多协议演示、性能与故障报告、架构决策记录。

**验收**　逐条核对 1.3 和 1.4 节，附测试命令、输入和结果。演示从一个点位的现场读数追踪到 MQTT 消息、历史记录和页面，再复现断网与恢复。

**最终交付 · 第 16 周**　两阶段功能验收完成后，统一整理部署配置和复现流程。

### 第 16 周｜部署、复现与版本发布

**目标**　让首次接触项目的开发者按 README 启动系统，看到演示数据并能独立运行测试。

**动手任务**
- [ ] 16.1 盘点本地直采和边缘网关两种运行方式的环境与配置，涵盖平台、网关、Broker、存储和协议模拟器。外部化凭据，统一环境变量、日志和监听参数，验证本地启动与验收脚本。
- [ ] 16.2 为前端、后端、网关和模拟器准备镜像，配置 HTTP 与 WebSocket 转发，核对容器和 JVM 默认时区。
- [ ] 16.3 用 Docker Compose 编排 MySQL、Redis 和应用服务。直采模式可独立启动，网关模式按需增加 MQTT Broker 和网关，注明时序库、OPC UA 与宿主机虚拟串口的接入步骤。
- [ ] 16.4 准备独立演示库、迁移脚本、告警规则和持久化卷，验证首次初始化、重启和演示数据重置。
- [ ] 16.5 编写一键集成测试和 5 分钟演示脚本，覆盖模拟读数、存储、可视化、告警触发与恢复，并验证网关断网补传。
- [ ] 16.6 更新 README、OpenAPI、数据模型 ER 图、架构图和模块边界，写明系统要求、启动、测试、常见问题、已知限制和安全边界。
- [ ] 16.7 在干净环境中按 1.5 节验收，保存测试结果、演示录像或截图，发布 v0.1.0。

**可交付**　v0.1.0 发布包、两种运行方式的部署手册、自动化测试和演示资料。

## 06｜每周固定执行节奏

| 时段 | 建议投入 | 具体动作 |
| --- | --- | --- |
| 周一/周二 | 2 小时 | 学概念、读协议/官方文档、写一页概念笔记 |
| 周三/周四 | 4 小时 | 与 Codex 讨论核心路径，小步实现并核对关键代码 |
| 周五 | 2 小时 | 单元测试、集成测试、故障注入 |
| 周末 | 2–7 小时 | 联调、性能/异常分析、代码整理、周报、提交版本 |

**每次学习的最小闭环**　明确目标 → 与 Codex 讨论并对照官方资料 → 小步实现 → 运行测试并核对结果 → 更新笔记和提交 Git。

**进度调整原则：**连续两周未验收，不启动新模块；删去非关键 UI/进阶功能，优先完成协议、采集、存储、异常处理的主链路。每阶段以验收证据而不是“代码写完了”为完成标准。

## 07｜Codex 协作规约与任务模板

仓库已有[项目规范](AGENTS.md)和[后端编码规范](backend/AGENTS.md)。以下模板用于说明学习任务，结合当前周次、相关文件和验收条件使用。

```markdown
# IoT-Lab Codex 协作规约
你是我的 Java 工业物联网结对工程师与技术导师。

## 项目背景
- 开发者：3 年以上 Java 后端经验；目标是工业 IoT / Modbus / 设备采集。
- 环境：纯软件模拟，不连接真实生产设备。
- 技术栈包括 Java 25、Spring Boot 4.x、Maven、MyBatis-Plus、Lombok、MySQL 8、Redis 7、Vue 3。
- 架构：第一阶段采用模块化单体，第二阶段复用采集器并增加独立网关与 MQTT 上报。

## 必须遵守
1. 先理解现有代码和需求，再修改；不擅自引入微服务或重构仓库。
2. 仅修改当前任务所需的文件，并说明改动原因和验证结果。
3. 对无法确认的第三方 API、依赖版本、协议细节明确说明“需核验”，不得编造。
4. 每个新增功能先给验收条件和测试建议；关键协议路径必须有负面测试。
5. 内部寄存器使用 0-based 协议地址；明确 Unit ID、FC、类型、寄存器顺序。
6. 同设备串行轮询；跨设备有界并发；失败必须可追踪且不能阻塞其他设备。
7. 数据值必须关联 collectedAt 和 GOOD/BAD/STALE 质量码。
8. 写操作仅在本地模拟器中使用：需白名单、鉴权、范围校验、操作审计。
9. 不输出虚假的运行结果；不能执行的测试需给出命令与预期证据。
10. 回答结构：理解/假设 → 设计 → 变更文件 → 实现 → 测试 → 风险/待核实。

## 协作方式
- 讲概念时，结合当前仓库中的代码、报文或文档解释原理，并给可复现的最小示例。
- 做实现时，先明确接口契约与边界条件，再修改仓库文件并运行相关检查。
- 排错时，先检查可访问的异常堆栈、日志、环境版本和复现步骤，必要时请学习者补充现场信息。
- 代码审查时，按正确性、并发、资源泄漏、安全和可测试性排序。
- 当需求与上述原则冲突时：指出冲突，不直接覆盖约定。
```

### 7.1 与 Codex 的分工

| 场景 | Codex 可以做 | 你需要亲自确认 |
| --- | --- | --- |
| 协议学习 | 解释报文、推导寄存器值、提出边界案例 | 对照 Modbus 官方规范和抓包 |
| 编码 | 小步实现、补充注释和测试、运行构建 | 接口设计、API 版本、线程安全、资源关闭 |
| 数据建模 | 给出字段与索引建议 | 真正的查询模式、迁移结果、数据质量 |
| 调试 | 结合日志复现问题、排查并验证修复 | 复现条件及修复前后的证据 |
| 总结 | 更新学习笔记、README 和周报 | 文档里的成果与仓库和测试证据一致 |

### 7.2 通用任务提示词（复制使用）

**A. 概念学习**

```text
我正在学习工业 IoT 项目第【N】周，今天的概念是【主题】。
已有背景：Java 3 年以上。相关实现或笔记在【仓库文件路径】。
请依次：1）给一段准确原理；2）结合 Modbus 场景举例；
3）列出3个典型陷阱；4）设计5道自测题；5）指出需要核对的官方资料。
不要一次性生成完整业务系统。
```

**B. 最小实现**

```text
当前目标：【单个可交付任务】；验收：【明确的输入/输出和测试】。
限制：Java 25；只修改【模块/文件】；中间件范围【本周计划】；不能连接生产设备。
请先说明接口和验收用例，再完成必要的文件修改并运行相关验证。
请记录修改位置、实际运行的命令和结果，以及需要核实的 API 版本差异。
```

**C. Debug**

```text
实际行为：【现象】；预期行为：【结果】；环境：【JDK/框架/依赖版本】。
最小复现：【命令】。异常栈见【日志文件路径或片段】，相关代码见【仓库文件路径】。
请按“证据→可能原因（按概率）→验证手段→最小修复→回归测试”回答。
如果证据不足，先提出最重要的3条检查项，禁止直接断言根因。
```

**D. 代码审查**

```text
请审查仓库中【文件路径或模块】的 Modbus 采集代码，本次只做审查。
重点：超时、连接泄漏、同设备并发、事务ID、字节序、非法数据、
重试风暴、数据质量、SQL批量写入、安全写入白名单。
按 P0/P1/P2 列出问题，每条包含行号、复现条件、风险与最小修复建议。
```

**E. 每周复盘**

```text
这是第【N】周原定目标：【目标】；已提交 commit：【列表】；
测试结果：【命令和结果】；实际问题：【列表】；下周可用时间：【小时】。
请输出：1）完成/未完成与证据；2）本周知识漏洞；3）技术债优先级；
4）下周不超过5项的计划；5）一份简洁 CHANGELOG 草稿。
请对照仓库里的提交和已经核实的测试结果，明确各项任务的完成状态。
```

### 7.3 每次协作提供的信息

开始一项任务时，先说明目标、修改范围和验收条件。已有代码和文档可以直接用仓库相对路径引用。

1. [项目规范](AGENTS.md)、[后端编码规范](backend/AGENTS.md)、[项目运行说明](README.md)和本周任务进度。
2. 已记录的接口、地址规范和异常策略，例如 `docs/decisions.md`。
3. 相关源码、测试或技术笔记的路径。
4. 复现命令、实际现象和异常日志。日志在仓库外时，提供与问题相关的片段。
5. 需要对照的 Git 提交或本周任务清单。

排查问题时，为日志保留发生时间和完整异常链。环境差异会影响复现时，一并说明实际使用的 JDK、依赖版本和启动方式。

## 08｜测试矩阵与质量门禁

| 类别 | 最少覆盖场景 | 验收判断 |
| --- | --- | --- |
| 协议帧 | 正常响应、事务 ID 不一致、长度错误、异常码 | 无错误值进入业务层 |
| 寄存器 | UINT16/INT16/UINT32/FLOAT32、4 种顺序、scale | 测试输入输出有黄金样例 |
| 调度 | 在线改频、停用、手动与定时并发、长短周期冲突 | 无重复注册、设备重入、长期饥饿或无界积压 |
| 网络 | 连接拒绝、超时、服务端关闭、间歇断线 | 状态准确、能恢复、错误隔离 |
| 存储与查询（第 4 周） | 自动入库、重复与迟到样本、设备断线恢复、历史分页与分钟统计 | 历史去重、最新值不回退、质量变化正确、查询与统计可复核 |
| 存储故障（第 7 周） | Redis 中断、历史批量写入失败、MySQL 整库中断 | 降级、重试与补偿策略明确，积压、丢失和恢复结果可核对 |
| 告警 | 触发、重复抑制、恢复、确认、重启恢复 | 不遗漏且不重复刷屏 |
| 控制 | 未授权、不可写、越界、重复 request_id | 请求被拒绝或安全幂等 |
| 前端 | 数据过期、断线、时间范围、空数据 | 不把历史值误显示为实时值 |
| MQTT | 身份与 Topic 权限、畸形消息、会话重连、异常断开 | 拒绝越权与无效消息，能恢复订阅并识别网关状态 |
| 边缘网关 | 上行断网、进程重启、确认丢失、缓存满、补传乱序 | 容量内已持久化样本可对账，溢出有记录，最新值不回退 |
| 时序存储 | 相同数据回放、降采样、原始数据过期 | 汇总可复算，保留窗口符合设计 |
| 多协议 | OPC UA 重订阅、RTU 校验失败及串口争用 | 无重复订阅，同串口串行，异常读数不覆盖有效值 |

### 8.1 每次提交前的最小门禁

```bash
mvn -f backend/pom.xml -q test
# 若当前模块依赖容器测试，再执行集成测试 profile：
# mvn -f backend/pom.xml verify -Pintegration-test
# 在前端目录使用 package.json 指定的 pnpm 版本
cd frontend
corepack pnpm test
corepack pnpm build
```

每次提交必须至少满足：可编译、单测通过、没有密钥进入 Git、README 的启动步骤不失效。每个阶段合并到主分支前增加一项端到端验证。

### 8.2 缺陷报告模板

```text
问题编号：BUG-xxx
环境：OS / JDK / 服务版本 / 设备模拟配置
复现步骤：1 ... 2 ... 3 ...
期望行为：
实际行为：
日志/请求报文：
初步假设（非事实）：
修复提交：
回归测试命令与结果：
```

## 09｜学习记录与里程碑文件模板

### 9.1 学习进度与运行说明

在本计划的每周任务清单中勾选已验证的事项。环境要求、启动方式或测试命令发生变化时，同步更新 [README.md](README.md)。

### 9.2 `docs/weekNN-report.md`（每周复盘）

```markdown
# 第 NN 周复盘
- 本周目标：
- 已交付（附 commit/截图/测试报告）：
- 未完成及原因：
- 本周学会的三个概念：
- 最有价值的 Bug / 根因：
- Codex 的协助内容、需要复核或纠正的问题：
- 下周最重要的三件事：
- 实际学习时长：
```

### 9.3 ADR 模板：`docs/adr/0001-xxx.md`

```markdown
# ADR-0001：为什么采用模块化单体
状态：Accepted
背景：<目前约束>
决策：<选择和边界>
替代方案：<为什么暂不选>
后果：<收益、成本与后续迁移触发条件>
验证方式：<测试、指标、演示>
```

## 10｜项目启动清单（第 0 天）

- [ ] 安装 JDK 25、Maven、Git、Docker、IDEA/VS Code。
- [ ] 本地准备 Node.js LTS（仅前端阶段）、MySQL 8、Redis 7（可通过 Compose）。
- [ ] 新建空仓库并启用 `.gitignore`；确认数据库密码与本地配置不提交。
- [ ] 创建 `AGENTS.md`、`backend/AGENTS.md`、`README.md`、`docs/decisions.md`。
- [ ] 确认 Modbus 模拟端只绑定 `127.0.0.1:1502` 或隔离开发容器网络。
- [ ] 记录官方文档地址；在依赖确定后生成 `docs/dependencies.md`。
- [ ] 创建第一个 issue：`W01-01 读取两个 Holding Registers`。

**推荐第一条 Git 提交：**`chore: bootstrap industrial iot lab`。

## 11｜16 周后的可选专题

| 进阶主题 | 前置条件 | 独立可交付项目 |
| --- | --- | --- |
| 多网关管理 | 单网关补传验证通过 | 设备归属迁移、配置版本分发与回滚实验 |
| 长期历史归档 | 已完成时序库对比 | 对象存储归档、历史恢复和查询成本测算 |
| 可观测性 | 20 台模拟设备长跑完成 | Prometheus/Grafana、延迟和成功率仪表盘 |
| 工业安全 | 已了解基本网络隔离 | 威胁建模、最小权限、审计、安全写入策略 |

## 12｜官方参考资料与核验原则

1. Modbus Organization，规范下载入口：https://www.modbus.org/modbus-specifications
2. [Modbus Application Protocol Specification V1.1b3（官方规范本地副本）](docs/modbusprotocolspecification.pdf)
3. [Modbus TCP 实现指南 V1.0b（官方指南本地副本）](docs/messagingimplementationguide.pdf)
4. digitalpetri/modbus，Java 17+ Client/Server：https://github.com/digitalpetri/modbus
5. digitalpetri TCP 客户端官方示例：https://github.com/digitalpetri/modbus/blob/master/docs/user/how-to/clients/read-and-write-over-tcp.md
6. PyModbus 模拟器文档：https://pymodbus.readthedocs.io/en/stable/source/simulator.html
7. Spring Boot 文档：https://docs.spring.io/spring-boot/index.html
8. Testcontainers 文档：https://java.testcontainers.org/
9. Vue 3 文档：https://vuejs.org/guide/introduction.html
10. [Spring 调度与线程池](https://docs.spring.io/spring-framework/reference/integration/scheduling.html)
11. [MySQL 批量插入](https://dev.mysql.com/doc/refman/8.0/en/insert-optimization.html)与 [Redis Hash](https://redis.io/docs/latest/develop/data-types/hashes/)
12. [MQTT 协议规范入口](https://mqtt.org/mqtt-specification/)与 [EMQX 文档](https://docs.emqx.com/en/emqx/latest/)
13. [TDengine 文档](https://docs.tdengine.com/)与 [Apache IoTDB 官网](https://iotdb.apache.org/)
14. [OPC UA Part 4 订阅服务](https://reference.opcfoundation.org/Core/Part4/v105/docs/5.14)
15. [Modbus 串行链路规范下载](https://www.modbus.org/modbus-specifications)，查阅 Modbus over Serial Line Specification and Implementation Guide。

**核验原则**　协议行为按对应协议规范核对。Java API 和依赖以仓库配置、所安装版本的官方文档、示例和源码为准。将重要核验结论写入 `docs/decisions.md`。

---

## 使用 Codex 结对学习

1. 开始一周时，告诉 Codex 当前周次、要解决的任务和验收条件。
2. 每次聚焦一个问题，可指定代码或文档路径，让 Codex 讲解、修改或验证。
3. 完成任务后，更新本周任务清单，在周报中记录仍待解决的问题。
4. 每周结束时，用实际测试、演示和提交记录整理周报，经本人核对后提交。
5. 达到当前阶段的验收条件后，进入下一阶段。

学完每个阶段后，用自己的话说明协议、实现和关键边界，并独立复现关键测试结果。
