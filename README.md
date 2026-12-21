# IoT-Lab

用 Java 和本地 PyModbus 模拟电表练习 Modbus TCP 通信。第 1 周用 Socket 读取原始报文，第 2 周通过 Spring Boot 从 MySQL 加载设备、点位和任务配置，再用 `modbus-tcp` 读取并解码。学习进度见[全周期学习计划](IoT_Lab_全周期学习计划.md)。

已准备好数据库和模拟器时，可从[动态采集调度](#动态采集调度)或[使用 Apifox 手动采集](#使用-apifox-手动采集)开始。启动服务默认会轮询开发库中符合条件的设备，请使用隔离的模拟环境。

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

## 批量读取

执行 `POST /api/collect-tasks/10/execute` 时，[BatchReadPlanner](iot-protocol/src/main/java/com/maxqiu/iotlab/protocol/BatchReadPlanner.java) 把示例电表的两个 FC03 点位合为一块。请求 PDU 为 `03 00 00 00 02`，响应 PDU 为 `03 04 08 9D 02 0B`。去掉功能码和字节计数后，按点位相对块起点的偏移切分数据，再交给单点解码器。

| 点位 | 寄存器地址 | 块内字节偏移 | rawHex | 工程值 |
| --- | --- | --- | --- | --- |
| 电压 | 0 | 0 | `08 9D` | 220.5 V |
| 电流 | 1 | 2 | `02 0B` | 5.23 A |

- 同一设备、同一任务内，按功能码分组后合并相邻或重叠的地址。遇到空洞就开始新块，避免读取未配置的地址。返回结果仍按点位地址和 ID 排序。
- FC03、FC04 每块最多 125 个寄存器。若只剩一个寄存器的空间，双寄存器点位整体移到下一块。相同地址的多个点位各自解码。
- FC01、FC02 每块最多 2000 位。首地址对应首字节最低位，每个 BOOL 点位还原为 `00` 或 `01`。响应数据长度与块大小不符时整轮失败。协议约定见[Modbus 应用协议第 6.1–6.4 节](docs/modbusprotocolspecification.pdf)。

运行[规划器测试](iot-protocol/src/test/java/com/maxqiu/iotlab/protocol/BatchReadPlannerTest.java)和[手动采集报文测试](iot-server/src/test/java/com/maxqiu/iotlab/server/service/MeterReadServiceTest.java)即可复现。后者在本机临时端口校验电压和电流只发一次 FC03，另一个 FC04 点位单独请求。无需 MySQL 或外部模拟器。

```powershell
mvn -B -ntp -pl iot-server -am "-Dtest=BatchReadPlannerTest,MeterReadServiceTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

## 协议客户端

[MeterReadService](iot-server/src/main/java/com/maxqiu/iotlab/server/service/MeterReadService.java) 校验任务和点位配置，再由设备会话管理器选择连接。[Spring 配置](iot-server/src/main/java/com/maxqiu/iotlab/server/config/ProtocolClientConfiguration.java) 用 `ModbusReader::new` 注册工厂。应用启动时只创建工厂，调用 [ProtocolClientFactory.open](iot-protocol/src/main/java/com/maxqiu/iotlab/protocol/ProtocolClientFactory.java) 时才按设备地址、端口、Unit ID 和超时时间创建 [ModbusReader](iot-protocol/src/main/java/com/maxqiu/iotlab/protocol/ModbusReader.java)。

[ProtocolClient](iot-protocol/src/main/java/com/maxqiu/iotlab/protocol/ProtocolClient.java) 当前面向 Modbus 只读操作。连接测试在握手成功后直接关闭客户端。单点试读调用 `read(ModbusReadSpec)`，任务采集在同一连接上逐块调用 `read(ReadBlock)`。两者都返回原始数据字节，点位解码规则由调用方应用。

[ProtocolException](iot-protocol/src/main/java/com/maxqiu/iotlab/protocol/ProtocolException.java) 保留驱动异常链。超时返回 HTTP 504，建连失败、设备异常响应、响应长度错误和其他通信失败返回 HTTP 502。设备异常响应保留功能码和异常码，便于区分地址错误与网络故障。

## 长连接管理

[DeviceSessionManager](iot-server/src/main/java/com/maxqiu/iotlab/server/service/DeviceSessionManager.java) 按设备 ID 管理连接。连接测试、单点试读和整轮采集共用设备锁。同一台设备的一轮采集结束后，下一次操作才能访问该设备。不同设备可以并行通信。

| 场景 | 连接行为 |
| --- | --- |
| 连续执行任务 10 | 首轮建连，后续轮次复用已连接的客户端。每轮仍重新查询配置并规划读取块 |
| 试读启用设备上的点位 | 主机、端口、Unit ID 和超时都匹配时复用连接。驱动在建连时固定超时，切换超时会重建连接 |
| 测试 TCP 握手 | 独立建立临时连接，验证后立即关闭，已有采集连接保持不变 |
| 修改设备名称或回滚配置变更 | 保留原连接 |
| 通过接口修改连接参数、停用或删除设备 | 事务提交后等待当前操作结束，释放旧连接。停用期间拒绝任务采集，手动诊断使用临时连接 |
| 设备返回异常码 | 保留仍然可用的连接。手动采集返回错误，自动采集标记故障块后继续读取其他块 |
| 检测到断线、请求超时或通信失败 | 复用前已发现断线则直接重建。读取中途失败则丢弃连接，自动采集由调度器安排重试，下次访问时重新建连 |
| 应用关闭 | 拒绝新操作，等待在途操作结束，逐台关闭客户端，再释放 Netty 和 Modbus 共享资源 |

当前没有后台心跳或空闲回收。直接修改数据库时，应用在下次访问该设备时重新检查连接参数。

使用本机临时端口运行[会话并发测试](iot-server/src/test/java/com/maxqiu/iotlab/server/service/DeviceSessionManagerTest.java)和 [TCP 读写测试](iot-server/src/test/java/com/maxqiu/iotlab/server/service/MeterReadServiceTest.java)。后者用一次 TCP 握手完成两轮采集，并模拟请求发出后设备断线、下一轮重新连接。

```powershell
mvn -B -ntp -pl iot-server -am "-Dtest=DeviceSessionManagerTest,MeterReadServiceTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

另可在已建表的 MySQL 开发库运行[设备变更集成测试](iot-server/src/test/java/com/maxqiu/iotlab/server/service/DeviceSessionIT.java)。该测试会提交临时设备的新增、修改和删除事务，验证回滚、改名、切换 Unit ID、停用和删除对真实 TCP 连接的影响。测试结束会清理临时设备，自增序号会前移。

```powershell
mvn -B -ntp -pl iot-server -am "-Dtest=DeviceSessionIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

## 动态采集调度

使用已导入 [week02.sql](sql/week02.sql) 的 MySQL 开发库，启动[模拟电表](#读取模拟电表)，再执行以下命令。默认任务 10 每秒采集一次，开启 DEBUG 日志可以看到任务开始时间、耗时、点位值和触发合并记录。

```powershell
mvn -B -ntp -pl iot-server -am package
java -jar .\iot-server\target\iot-server-0.0.1-SNAPSHOT.jar --server.address=127.0.0.1 --logging.level.com.maxqiu.iotlab.server.service.CollectionScheduler=DEBUG --logging.level.com.maxqiu.iotlab.server.telemetry=DEBUG
```

[CollectionScheduler](iot-server/src/main/java/com/maxqiu/iotlab/server/service/CollectionScheduler.java) 启动时从数据库加载任务。设备和任务都启用、任务有至少一个同设备的启用点位、周期及超时均大于零时才注册。通过接口修改设备、点位或任务后，事务提交会触发异步刷新，回滚不触发刷新。定期核对还能发现直接写库的变化。查询失败时保留原定时任务，下次核对时重试。

| 操作 | 调度行为 |
| --- | --- |
| 新增任务并分配点位 | 注册后等待一个周期再首次执行 |
| 修改 `intervalMs`、`retryCount` 或通过接口修改设备连接参数 | 取消原周期和待执行的重试，重新计时，丢弃排队的旧回调 |
| 改名、修改超时、重复刷新 | 周期不变时保留原句柄，下轮采集读取最新配置 |
| 停用设备或任务、解除最后一个启用点位、删除任务 | 取消后续触发，允许已开始的一轮完成 |
| 重新启用或重启服务 | 重新加载符合条件的任务，停机期间的轮次不补跑 |

调用 `GET /api/collect-tasks` 确认任务 ID 和所属设备。以下是 `PUT /api/collect-tasks/{id}` 的完整请求示例。请替换为开发库中的实际任务和设备，保留需要的字段值。将 `enabled` 改为 0 可停用，重新启用时改回 1。任务不能跨设备转移。

```json
{
    "deviceId": 1,
    "taskName": "电表快速采集",
    "intervalMs": 200,
    "timeoutMs": 2000,
    "retryCount": 0,
    "enabled": 1
}
```

定时线程只负责触发，工作池调用 `MeterReadService.collect` 生成[点位样本](#点位样本与数据质量)。自动和手动采集共用读取规划器及设备会话。一台设备最多占用一个自动采集工作项。设备忙时，同一任务重复到期只保留一次待执行请求，不同任务按首次到期顺序执行。工作池饱和时记录告警并跳过本次提交，下次到期再尝试。

| 应用配置 | 默认值 | 含义 |
| --- | --- | --- |
| `iot.collection.enabled` | `true` | 启动时设置 `--iot.collection.enabled=false` 只使用手动采集 |
| `iot.collection.refresh-interval-ms` | 5000 | 两次数据库定期核对之间的等待时间，单位毫秒 |
| `iot.collection.worker-threads` | 5 | 自动采集工作线程数 |
| `iot.collection.queue-capacity` | 64 | 工作池等待队列最多容纳的设备数 |
| `iot.collection.initial-backoff-ms` | 500 | 设备首次通信失败后的等待时间，单位毫秒，必须大于零 |
| `iot.collection.max-backoff-ms` | 30000 | 单次退避的上限，单位毫秒，须大于或等于初始等待时间 |

当前调度按单实例设计。同一个开发库只启动一个启用自动采集的服务实例，避免多实例重复轮询。

[调度单元测试](iot-server/src/test/java/com/maxqiu/iotlab/server/service/CollectionSchedulerTest.java)无需数据库。[调度集成测试](iot-server/src/test/java/com/maxqiu/iotlab/server/service/CollectionSchedulerIT.java)需要已导入示例任务 10 的 MySQL 开发库，使用真实定时器和工作池，替换设备读取服务。测试提交并清理临时设备、任务及点位，自增序号会前移。

```powershell
mvn -B -ntp -pl iot-server -am "-Dtest=CollectionSchedulerTest,CollectionSchedulerIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

## 失败重试与断线恢复

自动采集按任务的 `retryCount` 限制每轮额外尝试次数，按设备 ID 共享退避时间。连接失败、超时、通信中断时，调度器清空同设备的待执行请求，通过一次性定时回调安排重试。等待期间不占用工作线程或设备锁，其他设备照常运行。每次重试重新读取配置，从第一个读取块开始，避免把断线前后的数据拼成一轮。

以任务 10 的 `retryCount=1` 为例，等待时间从每次失败结束时算起。

| 发生的情况 | 下一步 |
| --- | --- |
| 首次采集遇到断线 | 等 500 ms 后重新建连，额外尝试一次 |
| 重试仍然失败 | 本轮结束。设备退避 1000 ms，之后由该设备首个到期的正常周期发起新一轮 |
| 新一轮仍然失败 | 本轮重新计算重试次数，等待时间继续按 2000、4000、8000、16000、30000 ms 增长，之后保持 30000 ms |
| 自动采集成功 | 清除退避，继续原周期，跳过的轮次不补跑 |

`retryCount=0` 时没有额外尝试，持续离线的设备仍受退避保护。设备异常响应、响应格式错误、配置或解码错误不安排通信重试。收到 `0x02` 时会报告非法数据地址、功能码、起始地址和读取数量。手动采集、连接测试和单点试读保留单次尝试语义，可以在退避期间诊断设备，仍须等待同设备正在进行的读写结束。

[调度测试](iot-server/src/test/java/com/maxqiu/iotlab/server/service/CollectionSchedulerTest.java)用可控时钟验证上限、取消和恢复。[断线测试](iot-server/src/test/java/com/maxqiu/iotlab/server/service/MeterReadServiceTest.java)用本机 TCP 服务在第二个读取块断开连接，检查重试是否通过新连接完整重读。可用以下命令单独运行。

```powershell
mvn -B -ntp -pl iot-server -am "-Dtest=CollectionSchedulerTest,MeterReadServiceTest,ModbusReaderTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

## 点位样本与数据质量

[ModbusSampleBatch](iot-server/src/main/java/com/maxqiu/iotlab/server/service/ModbusSampleBatch.java) 按点位判断质量。调度器在一轮结束后向 [PointSampleSink](iot-server/src/main/java/com/maxqiu/iotlab/server/telemetry/PointSampleSink.java) 交付一批不可修改的 [PointSample](iot-server/src/main/java/com/maxqiu/iotlab/server/telemetry/PointSample.java)，按点位地址、ID 排序。每次重试重新采集整轮，只交付最后一次尝试的结果。手动执行和单点试读仍通过 HTTP 返回原有结果，不进入样本流。

| 样本字段 | 含义 |
| --- | --- |
| `sampleId` | 每个样本独立的 UUID。后续重发同一样本应保留原 ID |
| `deviceId`、`pointId` | 设备和点位的数据库主键 |
| `value`、`raw` | 换算后的数值或布尔值，以及点位的十六进制原始字节。开关量按位拆成 `00` 或 `01` |
| `quality` | 本次有效为 `GOOD`，失败为 `BAD`。第 4 周查询最新值时再按新鲜度判断 `STALE` |
| `collectedAt` | UTC 毫秒时间。同一读取块共用收到响应的时刻，未收到响应时记录确认失败的时刻 |
| `failureType`、`failureReason` | 失败类别和具体原因。成功时两者均为空，失败时 `value` 为空 |

例如电压点位收到 `08 9D`，工程值为 `220.5`，质量为 `GOOD`。同一块内若另一个 FLOAT32 点位解出 NaN，只有该点位为 `BAD`，保留原始字节并标记 `DECODE`。

| 场景 | 自动采集的处理 |
| --- | --- |
| 单个点位配置无效 | 标记 `CONFIGURATION`，其余有效点位继续参与规划 |
| 设备明确返回异常码 | 整个请求块标记 `DEVICE_RESPONSE`，继续读其他块 |
| 响应长度错误、超时或通信中断 | 故障块分别标记 `INVALID_RESPONSE`、`TIMEOUT` 或 `COMMUNICATION`，后续未读点位标记 `NOT_READ`，保留本次已读取的结果 |
| 建连失败 | 所有需要访问设备的点位记录连接失败或超时。退避期间跳过的周期不生成样本 |

当前 [日志接收器](iot-server/src/main/java/com/maxqiu/iotlab/server/telemetry/LoggingPointSampleSink.java) 只输出 DEBUG 日志。交付发生在设备锁和调度锁之外，由采集工作线程同步调用。接收器报错时记录日志，当前批次不补发，也不会触发设备重读。第 4 周再接入 Redis 和历史存储。

使用示例 MySQL 配置并启动模拟电表后，运行[样本集成测试](iot-server/src/test/java/com/maxqiu/iotlab/server/service/PointSampleIT.java)。测试只注册任务 10，用有界队列接收两轮实际读数，核对电压、电流、原始值、质量、时间和样本 ID。

```powershell
mvn -B -ntp -pl iot-server -am "-Dtest=PointSampleIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

## 第 3 周五台电表验收

[十分钟运行报告](docs/week03-report.md)包含每个任务的周期偏差、执行耗时、排队深度和故障恢复过程。复现时需要配置好开发库的三张表，无需另外启动应用或 Python 模拟器。

```powershell
mvn -B -ntp -pl iot-server -am "-Dtest=Week03RunIT" "-Dweek03.run=true" "-Dsurefire.failIfNoSpecifiedTests=false" test
python .\iot-simulator\week03_report.py
```

[Week03RunIT](iot-server/src/test/java/com/maxqiu/iotlab/server/service/Week03RunIT.java) 启动 5 个只监听本机临时端口的 [FC03 模拟电表](iot-server/src/test/java/com/maxqiu/iotlab/server/service/TestMeter.java)。测试只调度本次新建的任务，提交并清理 5 台设备、6 个任务和 10 个点位。自增序号会前移。等待 Maven 正常结束，强制终止进程可能会留下编码以 `W3_` 开头的测试设备。

测试会预热约 5 秒，再运行 600 秒。日志追加到 `iot-server/target/week03-run.log`。[统计脚本](iot-simulator/week03_report.py)使用 Python 标准库，读取最近一次运行，校验原始请求、样本值、同设备会话重叠和改频结果，在 `iot-server/target/week03/` 下输出逐次记录、汇总、事件 CSV 和时间线图。重新运行不会覆盖文档中的验收数据。

查看 DEBUG 日志时可按以下字段定位同一轮采集。计划时刻和实际时刻均为 Unix 毫秒，重试序号 0 表示正常周期。

| 日志前缀 | 后续字段顺序 |
| --- | --- |
| 采集触发 | 设备 ID、任务 ID、周期毫秒、计划时刻、重试序号、触发时刻、工作池等待队列深度、处理方式 |
| 采集执行 | 设备 ID、任务 ID、周期毫秒、计划时刻、重试序号、实际开始时刻、执行耗时微秒、执行结果 |
| 会话占用 | 设备 ID、操作模式、获得锁后的纳秒读数、释放锁前的纳秒读数。仅供同一 JVM 内比较先后与耗时 |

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

选择 [controller 包](iot-server/src/main/java/com/maxqiu/iotlab/server/controller) 中的三个 `Iot*Controller`，用 Apifox Helper 预览接口。方法 Javadoc 首行为接口名，`@folder` 指定目录。预期共 17 个接口，分别位于 `设备管理/设备`（6 个）、`设备管理/点位`（6 个）和 `采集管理/采集任务`（5 个）。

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
- [MeterReadService](iot-server/src/main/java/com/maxqiu/iotlab/server/service/MeterReadService.java) 每次手动执行任务时重新查询设备和任务，只选择同时匹配设备 ID、任务 ID 且已启用的点位。先校验全部点位配置，再按任务的 `timeoutMs` 复用或建立连接，在同一连接上逐块读取，遇到失败结束本轮。
- FC01、FC02 读取 BOOL，字节顺序、比例和偏移量都留空。FC03、FC04 读取数值，这三项都要填写。单寄存器用 ABCD，双寄存器按手册配置。详见[设备、点位与采集任务](docs/设备、点位与采集任务.md)。
- 400 表示请求或解码配置有误，404 表示记录不存在，409 表示编码重复、关联冲突、设备或任务停用、任务无可采集点位。502 表示通信、设备响应或解码失败，504 表示超时。地址 2 超出模拟电表范围，试读应返回 502 和设备异常码 `0x02`。

### 运行接口集成测试

[IotApiIT](iot-server/src/test/java/com/maxqiu/iotlab/server/IotApiIT.java) 通过 Spring MVC 调用实际 Service、MySQL 和模拟电表。请使用已导入示例数据的开发库并启动模拟器，无需另启 Web 服务。测试会创建临时记录并回滚，MySQL 自增序号可能前移。

```powershell
mvn -B -ntp -pl iot-server -am "-Dtest=IotDatabaseIT,IotApiIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```
