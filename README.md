# IoT-Lab

用 Java 和本地 PyModbus 模拟电表练习 Modbus TCP 通信。第 1 周用 Socket 读取原始报文，第 2 周通过 Spring Boot 从 MySQL 加载设备、点位和任务配置，再用 `modbus-tcp` 读取并解码。学习进度见[全周期学习计划](IoT_Lab_全周期学习计划.md)。

已准备好数据库和模拟器时，可从[动态采集调度](#动态采集调度)或[使用 Apifox 手动采集](#使用-apifox-手动采集)开始。启动服务默认会轮询开发库中符合条件的设备，请使用隔离的模拟环境。

## 项目结构

| 目录 | 内容 |
| --- | --- |
| [backend/](backend/) | [Maven 父工程](backend/pom.xml)、Spring Boot 服务端、协议模块和第 1 周 Socket 示例 |
| [frontend/](frontend/) | Vue 3 管理端，使用 pnpm 管理依赖 |
| [simulator/](simulator/) | PyModbus 设备模拟器、采集报告和联调脚本 |
| [sql/](sql/) | MySQL 建表、升级和验收脚本 |
| [docs/](docs/) | 协议资料、OpenAPI 文档和各周复盘 |

在 IDEA 中导入 [backend/pom.xml](backend/pom.xml) 即可加载三个 Java 模块。下文的 Maven 命令从仓库根目录执行，若已进入 `backend/`，请省略 `-f backend/pom.xml`。

## 环境准备

在仓库根目录使用 PowerShell 执行以下命令。Java 构建需要 JDK 25 和 Maven。运行模拟电表还需 Python 3.10 或更高版本，首次使用时创建虚拟环境并安装依赖。

```powershell
python -m venv simulator/.venv
& .\simulator\.venv\Scripts\python.exe -m pip install -r .\simulator\requirements.txt
```

### MySQL 建表与升级

在仓库根目录启动 MySQL 命令行客户端（UTF-8），新库按顺序执行以下命令。

```sql
SOURCE sql/schema.sql
SOURCE sql/data.sql
```

[完整表结构](sql/schema.sql)包含 7 张表。[开发配置](sql/data.sql)保留 5 台电表、5 个任务、10 个点位及原始 ID，导出时没有告警规则。启动 `simulator/.venv/Scripts/python.exe simulator/week05_demo.py` 监听 15501 至 15505。单表协议测试使用 `server.py` 的 1502 端口。

**重置会删除全部业务表及后续配置变更。** 先停止服务并备份需要保留的配置，核对目标为开发库 `iot_lab`，再在同一客户端执行 `SOURCE sql/reset.sql`。脚本会重建表并恢复上述固定快照。重启前在本项目 Redis 库中用 `SCAN` 遍历 `iot:device:*:latest`，核对设备编号后用 `DEL` 删除对应键，避免旧读数被复用。[归档脚本](sql/archive)仅供回顾，演示和验收脚本使用独立数据库。

### 北京时间约定

开发环境使用北京时间（UTC+08:00）。后端直接调用 `LocalDateTime.now()`，沿用 JVM 默认时区。启动前确认系统和 JVM 使用北京时间。JDBC 和日志的时区配置不会改变 Java 业务代码取到的本地时间。

- 同一读取块共用一个采集时间。样本和设备状态保留毫秒精度，历史存储、告警判定和分钟统计直接使用 `LocalDateTime`。
- 接口和历史查询使用 `yyyy-MM-dd HH:mm:ss.SSS`，不附带时区。历史区间左闭右开。
- MySQL 会话固定为东八区。覆盖 JDBC 地址时保留 `connectionTimeZone=%2B08:00&forceConnectionTimeZoneToSession=true`。直接写库前设置 `SET time_zone = '+08:00'`。
- Redis 保留 Unix 毫秒时间戳。写入时用 `atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()`，读取时用 `LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault())`。无需迁移旧缓存。
- Spring 调度器沿用 `Instant` 表示计划时间与退避恢复时间，执行耗时使用 `System.nanoTime()`。
- [第 3 周报告脚本](simulator/week03_report.py)按北京时间解析无时区后缀的样本日志，也能读取带 `Z` 或偏移量的旧记录。

## 第 7 周稳定性测试

### 7.1 三相电表与点位初始化

[模拟器](simulator/week07_demo.py)只监听本机 `127.0.0.1:15701` 至 `15720`，每台电表使用独立端口，Unit ID 均为 1。设备和任务 ID 均为 77001 至 77020，点位 ID 为设备 ID × 100 加序号 1 至 20。每台一个 5 秒任务，单次请求超时 1000 ms，额外重试 0 次。正常一轮共 60 次批量读取、400 条样本。

| 功能码 | 零基地址 | 每台点位 | 解码方式 |
| --- | --- | ---: | --- |
| FC01 | 0–3 | 4 | 合闸、远程模式、风扇运行、高负载，均为 BOOL |
| FC03 | 0–7 | 8 | 三相电压 × 0.1 V、三相电流 × 0.01 A、频率 × 0.01 Hz、功率因数 × 0.001，均为 UINT16 |
| FC04 | 0、2、4、6 | 4 | 三相功率和总有功功率，FLOAT32，单位 W |
| FC04 | 8 | 1 | 累计电能，UINT32 × 0.001 kWh |
| FC04 | 10–12 | 3 | 三相温度，INT16 × 0.1 ℃ |

全部点位只读，数值按 ABCD 解码。电压、电流随时间变化，功率因数固定为 0.95。电能从电表序号 × 100 kWh 开始累加，重启模拟器后回到初值。

**初始化**　在仓库根目录启动 UTF-8 MySQL 客户端。先确认 `iot_lab` 已有[完整表结构](sql/schema.sql)，再执行下列命令。[初始化脚本](sql/demo/week07-demo.sql)创建独立库 `iot_lab_week07` 并复制七张空表。重复执行只补缺失的主键，不覆盖已改的配置，也不清空历史。保留此库专用于第 7 周。

```sql
SOURCE sql/demo/week07-demo.sql
```

**启动**　在第一个 PowerShell 窗口运行模拟器。单元测试使用临时回环端口，覆盖首尾设备、三类读取、越界地址和拒绝写入。

```powershell
& .\simulator\.venv\Scripts\python.exe simulator/test_week07_demo.py -v
& .\simulator\.venv\Scripts\python.exe simulator/week07_demo.py
```

看到 20 台电表启动成功后，在第二个 PowerShell 窗口启动后端。选择专用 Redis 逻辑库，示例使用 14 号库。首次运行前确认该库空闲。以下环境变量只用于当前窗口。

```powershell
Push-Location backend
try { mvn -B -ntp -pl iot-server -am -DskipTests package } finally { Pop-Location }
if ($LASTEXITCODE -ne 0) { throw '后端构建失败' }
$env:SPRING_DATASOURCE_URL = 'jdbc:mysql://mysql:3306/iot_lab_week07?useSSL=false&connectionTimeZone=%2B08:00&forceConnectionTimeZoneToSession=true&allowPublicKeyRetrieval=true'
$env:SPRING_DATA_REDIS_DATABASE = '14'
java -jar backend/iot-server/target/iot-server-0.0.1-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=18707
```

**验收**　等待自动采集至少 15 秒，在服务运行期间执行[对账 SQL](sql/acceptance/week07-01.sql)。首组应有 20 台 `ONLINE`，每台 20 个点位。第二组按最近 30 秒统计，FC01、FC03、FC04 分别覆盖 80、160、160 个点位，每点至少 2 条成功样本，失败数为 0。可打开 [1 号电表最新值](http://127.0.0.1:18707/api/devices/77001/latest)核对频率 50 Hz 和功率因数 0.95。结束时先停止后端，再停止模拟器，避免持续写入历史。

```sql
SOURCE sql/acceptance/week07-01.sql
```

### 7.2 采集运行指标与统计脚本

**记录指标**　按 7.1 初始化、构建并启动模拟器，在已设置第 7 周 MySQL 和 Redis 环境变量的窗口中，用下列命令启动后端。只启动一个采集实例。`iot.metrics` 默认关闭，开启 DEBUG 后记录自动采集结果、队列采样和在线数，不输出点位值。

```powershell
java -jar backend/iot-server/target/iot-server-0.0.1-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=18707 --logging.level.iot.metrics=DEBUG --logging.file.name=backend/iot-server/target/week07-metrics.log
```

**生成报表**　采集一分钟以上后停止后端，再停模拟器。在仓库根目录运行[统计脚本](simulator/week07_report.py)，仅依赖 Python 标准库。

```powershell
python simulator/week07_report.py backend/iot-server/target/week07-metrics.log
python simulator/test_week07_report.py -v
```

默认取最后一次 `BEGIN` 后的记录，按日志事件时间统计，输出到日志所在目录的 `week07-report/`。日志轮转时，将包含本次启动标记的归档及后续文件按时间从早到晚依次传入，支持 `.gz`。可指定 `--output` 目录，已有同名报表会被覆盖。`--start` 含起点，`--end` 不含终点，使用北京时间。

| 指标 | 统计口径 |
| --- | --- |
| `poll_success_rate` | 成功尝试数 ÷ 实际执行次数，范围 0–1。一次任务读取多个块仍算一次。无协议中断、样本非空且全部为 GOOD 才算成功。重试另计一次，合并、退避跳过、工作池拒绝和手动试读不进入分母。 |
| `poll_latency_ms` | 全部尝试的平均耗时，含失败。用单调时钟测量 `reader.collect`，包括配置读取、设备读数、解码和状态维护，不含工作池排队、退避等待和后续样本交付。另列 P95（升序第 ⌈0.95 × 次数⌉ 项）和最大值。 |
| `queue_depth` | 历史样本队列在交付入队后、队满时及批量写入结束时的观测峰值，单位为条，不含写入线程取走的批次。`worker_queue_depth` 单列工作池提交时等待的设备数峰值。采样间的瞬时峰值可能更高。 |
| `device_online_count` | 随配置核对查询已启用且状态为 ONLINE 的设备数，默认约每 5 秒一次，取窗口内末次结果。另列最小值。配置核对或计数失败时记 UNKNOWN，在线数留空。数据库中可保留上次运行的设备状态，建议先预热。 |

查看 [summary.csv](docs/week07/baseline/summary.csv) 核对整段统计，再用 [devices.csv](docs/week07/baseline/devices.csv) 按设备和任务定位失败，用 [timeline.csv](docs/week07/baseline/timeline.csv) 查看从窗口起点开始的每 10 秒变化。无尝试时成功率和延迟留空。设备表仅列有执行记录的任务，验收时还需核对设备数和每台尝试次数。`worker_rejected` 统计被拒绝的工作项，`history_dropped` 统计写入器报告丢弃的样本数，实际缺失仍需用样本 ID 对账。

**离线复现**　[联调日志片段](docs/week07/metrics.log)仅保留启动标记和两个窗口内的指标、时间。以下命令可复算[正常基线](docs/week07/baseline/)和[模拟器停机再启动](docs/week07/recovery/)的结果，无需启动服务。

```powershell
python simulator/week07_report.py docs/week07/metrics.log --start "2026-12-27 21:30:03" --end "2026-12-27 21:31:03" --output backend/iot-server/target/replay/baseline
python simulator/week07_report.py docs/week07/metrics.log --start "2026-12-27 21:31:03" --end "2026-12-27 21:31:33" --output backend/iot-server/target/replay/recovery
```

### 7.3 单台电表故障注入与隔离

按 7.1 启动[模拟器](simulator/week07_demo.py)，按 7.2 启动一个开启指标日志的后端。使用独立库 `iot_lab_week07`，保持 5 秒周期、1000 ms 超时和额外重试 0 次。故障只作用于本机模拟电表，写入仍被拒绝。

**手动切换**　在仓库根目录另开 PowerShell 窗口。序号为 1 至 20，例如 3 对应设备 77003、端口 15703。下例先让 3 号电表掉线，观察至少一轮采集后再单独运行恢复命令。

```powershell
$python = '.\simulator\.venv\Scripts\python.exe'
& $python simulator/week07_demo.py --set 3 offline
```

```powershell
& $python simulator/week07_demo.py --clear
```

用下表的模式替换 `offline`。开关一次只影响一台设备，切换目标时先恢复上一台。命令写入 `backend/iot-server/target/week07-fault.txt`，模拟器每 100 ms 检查一次，以模拟器输出的切换时间为准。文件缺失或内容为 `normal` 时恢复正常，无效指令保留原状态。重启会沿用文件中的指令。模拟器、命令和验收脚本可通过 `--fault-file` 指向同一路径。

| 模式 | 注入行为 | 目标设备每轮预期 |
| --- | --- | --- |
| `offline` | 关闭该端口和已有连接，恢复时重开原端口并保留电能状态 | OFFLINE，20 点 CONNECTION |
| `delay` | FC03 响应额外等待 300 ms | ONLINE，20 点 GOOD，耗时增加 |
| `exception` | FC03 返回异常码 0x02（非法数据地址） | ONLINE，FC03 的 8 点 DEVICE_RESPONSE，FC01、FC04 正常 |
| `dirty` | FC04 仅将 A 相功率改为 NaN，字节为 `7F C0 00 00` | ONLINE，仅序号 13 的点位 DECODE，其他 19 点正常 |
| `timeout` | 从进入此模式起每第 2、4、6…次 FC03 请求延迟 1500 ms，重连不重置计数 | 奇数次正常。偶数次 OFFLINE，FC01 的 4 点 GOOD、FC03 的 8 点 TIMEOUT、FC04 的 8 点 NOT_READ |

**自动验收**　先清除手动故障。确认后端监听 `127.0.0.1:18707`，日志路径与 7.2 一致。运行期间不要发起手动试读或额外的 FC03 请求，以免改变超时顺序。脚本等待新样本后按表格顺序测试，每种模式 2 轮，间歇超时 4 轮，每种模式解除后另验 1 轮恢复，共 17 轮，约 90 秒。脚本退出时尝试恢复正常，若被强制终止可运行 `--clear`。发生超时后客户端会断开，模拟器尝试发送迟到响应时可能提示 `Cancel send, because not connected!`。

```powershell
& .\simulator\.venv\Scripts\python.exe simulator/test_week07_demo.py -v
& .\simulator\.venv\Scripts\python.exe simulator/week07_acceptance.py --meter 3
```

[验收脚本](simulator/week07_acceptance.py)逐轮读取目标设备状态和最新值，以 `lastQuality` 和 `failureType` 核对失败点位，再核对指标中的耗时、失败类别及其他 19 台的成功次数。结果写入 `backend/iot-server/target/week07-faults/`，可用 `--log` 和 `--output` 指定当前日志和输出目录。日志应包含本次启动的 BEGIN 标记。

**MySQL 对账**　在同一客户端设置目标序号和脚本输出的时间范围，再运行[对账 SQL](sql/acceptance/week07-03.sql)。下例为本次实测，复测时替换起止时间。每台应有 340 条独立样本。仅目标设备有 90 条 BAD，最后一组单点差异查询应为空。

```sql
SET @meter = 3, @since = '2026-12-27 21:38:41.784', @until = '2026-12-27 21:40:06.768';
SOURCE sql/acceptance/week07-03.sql
```

验收记录见[开关日志](docs/week07/faults/simulator.log)、[目标设备逐轮读数质量](docs/week07/faults/faults.csv)、[逐设备统计](docs/week07/faults/devices.csv)、[时间序列](docs/week07/faults/timeline.csv)和 [MySQL 对账结果](docs/week07/faults/mysql.tsv)。

### 7.4 存储故障与恢复验证

[验收脚本](simulator/week07_storage.py)对比 Redis 中断、仅历史批量写入失败和 MySQL 整库不可达。每种故障维持两个 5 秒周期，20 台设备共执行 40 次。故障之间等待最新值接口返回 200、Redis 中 400 个点位的尝试时间全部推进、MySQL 中 400 个点位均出现本阶段的新 GOOD 样本。恢复最多观察 8 轮。

**环境与影响范围**　沿用 7.1 的独立演示库 `mysql:3306/iot_lab_week07`、`redis:6379` 的专用 14 号库和本机 20 台正常电表。关闭其他访问该演示库的采集实例，留出端口 18707。脚本自行启动和结束专用后端，保留历史与最新值，不清库、不停止共享服务。

- 两个随机回环端口分别转发后端的 Redis 和 MySQL 连接。中断时关闭已有连接并拒绝新连接。脚本用独立直连核对数据库和缓存。
- 单独测试历史写入时，验收连接对演示库的 `iot_point_history` 持有约 10 秒的 `READ` 表锁，**期间该表的其他写入也会等待**。需要该库的 `LOCK TABLES` 权限。脚本在 `finally` 中解锁，连接关闭也会释放锁。
- 专用后端的 Hikari 取连接超时为 700 ms，MySQL 会话的锁等待上限为 1 秒。短超时用于在单个采集周期内观察失败，实测耗时不代表默认配置。Redis 连接和命令超时沿用项目配置。凭据沿用后端配置或对应的用户名、密码环境变量。

**复现**　使用 Python 3.11 及以上版本，先按 7.1 初始化数据库并安装模拟器依赖。在第一个窗口清除设备故障，再启动电表。

```powershell
& .\simulator\.venv\Scripts\python.exe simulator/week07_demo.py --clear
& .\simulator\.venv\Scripts\python.exe simulator/week07_demo.py
```

在第二个窗口从仓库根目录运行以下命令。存储客户端依赖只用于联调，离线测试只用标准库。

```powershell
$python = '.\simulator\.venv\Scripts\python.exe'
& $python -m pip install -r simulator/requirements-storage.txt
& $python simulator/test_week07_storage.py -v
Push-Location backend
try { mvn -B -ntp -pl iot-server -am -DskipTests package } finally { Pop-Location }
if ($LASTEXITCODE -ne 0) { throw '后端构建失败' }
& $python simulator/week07_storage.py --no-retry
```

**本次结果**　[分阶段统计](docs/week07/storage/summary.csv)中，`not_sampled` 为计划点位次数减去实际生成数，`missing` 为已生成但最终查不到对应 ID 的数量。`redis_advanced` 统计相对阶段开始时 `lastAttemptAtMs` 增大的点位数，HTTP 状态取自 1 号电表最新值接口。队列列沿用 7.2 的观测峰值口径，空白表示本阶段没有队列事件。

| 故障 | 生成 / 入库 | 未采到 | 已采未入库 | Redis 推进 | HTTP | 故障解除后 |
| --- | ---: | ---: | ---: | ---: | ---: | --- |
| Redis 中断 | 800 / 800 | 0 | 0 | 0 | 503 | 前两轮仍未更新，第 3 轮 400 点均更新 |
| 仅历史写入失败 | 800 / 0 | 0 | 800 | 400 | 200 | 首轮新样本正常入库，失败的 4 批未补写 |
| MySQL 整库不可达 | 0 / 0 | 800 | 0 | 0 | 500 | 首轮重新读到配置，400 点恢复采集 |

程序从 `TelemetryService` 交付日志提取样本 ID，在最后一次恢复后对照 MySQL 新增行的 ID、设备、点位与质量。上表保留 7.4 当时的结果。当前版本用 `--no-retry` 复现历史丢弃行为，仍启用 Redis 降级，MySQL 连接不可用时最新值接口已改为 503。每次运行覆盖 `backend/iot-server/target/week07-storage/` 中的日志和 CSV。保留的证据包括[逐样本清单](docs/week07/storage/samples.csv)、[阶段记录](docs/week07/storage/run.log)和[后端日志节选](docs/week07/storage/backend-events.log)。

可从 `summary.csv` 选取任一行的起止时间执行[只读对账](sql/acceptance/week07-04.sql)。下例为本次 Redis 中断窗口，时间区间左闭右开。仅凭历史表中的零行无法区分后两种故障，须结合样本清单和采集日志。

```sql
SET @since = '2026-12-27 21:52:23.551', @until = '2026-12-27 21:52:33.548';
SOURCE sql/acceptance/week07-04.sql
```

### 7.5 存储降级、有限重试与数据补偿

沿用 [7.4 的独立环境和构建步骤](#74-存储故障与恢复验证)，保持 20 台电表正常运行。对照组执行上面的 `--no-retry` 命令，先另存结果，再从仓库根目录按默认策略复测。

```powershell
& .\simulator\.venv\Scripts\python.exe simulator/week07_storage.py
```

| 故障 | 处理策略 | 故障期生成 / 最终入库 | 解除后首次观测到恢复 |
| --- | --- | ---: | --- |
| Redis 中断 | 历史先入队。Redis 访问失败后暂停写入 1 秒，再放行一批新样本探测，告警照常判定 | 800 / 800 | 15,642 ms 后 400 个点位的最新尝试时间均推进 |
| 历史表锁等待超时 | 写入线程保留原批次并退避，采集线程继续入队 | 800 / 800 | 433 ms 后查到全部 800 个原 ID |
| MySQL 整库不可达 | 无法读取任务配置，保留后续调度，最新值查询返回 503 | 0 / 0 | 830 ms 后 400 个点位均有新 GOOD 样本 |

**历史补写**　默认最多额外尝试 7 次，等待间隔为 500、1,000、2,000 ms，之后保持 2,000 ms，累计最多等待 11.5 秒，另计数据库调用时间。仅对连接中断、锁等待超时等可恢复异常重试。重试保留原样本 ID、采集时间和值，依靠 `sample_id` 唯一键去重，不重读设备、不重放告警或 Redis 更新。

本次锁表约 10 秒。解锁前确认 800 个样本 ID 全部未入库，其中 200 条由写入线程持有，其余 600 条在队列中。首批在锁定期重试 3 次，解锁后第 4 次重试成功，随后按顺序写完积压。两组均生成 4,400 个独立 ID，逐个核对 MySQL 记录、归属和质量，结果如下。

| 运行方式 | 历史队列观测峰值 | 丢弃 | 补写 | 最终入库 |
| --- | ---: | ---: | ---: | ---: |
| [关闭历史重试](docs/week07/retry/no-retry.csv) | 200 | 800 | 0 | 3,600 |
| [默认重试](docs/week07/retry/summary.csv) | 600 | 0 | 800 | 4,400 |

**统计口径**　`retry_attempts` 按尝试发生阶段计次，`backfilled` 将解锁前缺失、解锁后查到的 ID 归到原采集阶段。`recovery_ms` 从解除故障起按约 200 ms 间隔检查，包含等待调度和检查耗时。关闭重试时历史恢复只检查 400 个点位的新样本。Redis 故障期有 120 条更新失败、680 条跳过，恢复后只刷新新读数。HTTP 恢复到 200 时仍可能读到旧值。

**补偿边界**　队列和当前批次都在内存中。队列满、永久错误、重试耗尽或进程退出均可能丢失历史。此次补写仅覆盖本轮已生成且仍保留的样本，无法追回 7.4 已丢弃的数据。MySQL 整库中断时 40 次任务执行失败，800 次计划点位采集没有生成样本，单列为 `not_sampled`，不填充虚拟读数。

查看[逐样本清单](docs/week07/retry/samples.csv)、[阶段记录](docs/week07/retry/run.log)和[后端日志节选](docs/week07/retry/backend-events.log)。按 7.4 的[对账 SQL](sql/acceptance/week07-04.sql)复核本次锁表窗口 `[2026-12-27 22:01:25.871, 2026-12-27 22:01:35.872)`，每点 2 条，合计 800 个独立 ID，全部 GOOD。

### 7.6 24 小时长跑测试

**2026-12-28 已完成长跑与复核。** [实测报告](docs/week07-report.md)记录 345,514 次采集和 6,910,280 条历史。两次单台故障注入期间，其余 19 台均按计划成功。全天少执行 86 次，出现 1 个完整的 10 秒采集空窗，[自动报告](docs/week07/soak/report.md)保留“需复核”判定。可用[只读 SQL](sql/acceptance/week07-06.sql)核对逐点样本和故障分类。

[长跑脚本](simulator/week07_soak.py)在 Windows 上管理一组独立的模拟电表和 Java 进程。沿用 [7.1](#71-三相电表与点位初始化) 的演示库 `iot_lab_week07`、Redis 14 号库和 5 秒周期。测试期间保持当前用户登录、系统唤醒、数据库和 Redis 可用。保留虚拟环境、脚本、应用配置及运行目录。不要同时运行其他连接该演示库的采集实例、存储故障验收或清库脚本。

**准备**　在仓库根目录执行。正式运行前检查 MySQL 主机可用空间。正常情况下每天计划触发 345,600 次设备采集，产生 6,912,000 条历史记录，另有索引和数据库日志开销。脚本检查本机运行目录至少有 2 GiB 可用空间，仅用于程序副本和测试输出。

```powershell
$python = (Resolve-Path .\simulator\.venv\Scripts\python.exe).Path
& $python -m pip install -r simulator/requirements-soak.txt
Push-Location backend
try { mvn -B -ntp -pl iot-server -am -DskipTests package } finally { Pop-Location }
if ($LASTEXITCODE -ne 0) { throw '后端构建失败' }
& $python -X utf8 simulator/week07_soak.py --smoke
```

**正式启动**　演练使用单独的 60 秒窗口。检查演练目录的 `report.md` 后，仅在没有长跑进程时执行以下命令。启动器把本次目录写入 `launch-*.out`，每个目录独立保存 JAR 和控制台日志，避免构建清理或轮转丢失启动记录。

```powershell
$root = (Get-Location).Path
$null = New-Item -ItemType Directory -Force -Path .week07-runs
$log = Join-Path $root ".week07-runs/launch-$(Get-Date -Format yyyyMMdd-HHmmss)"
Start-Process -FilePath $python -ArgumentList '-X','utf8','-u','simulator/week07_soak.py' -WorkingDirectory $root -WindowStyle Hidden -RedirectStandardOutput "$log.out" -RedirectStandardError "$log.err"
```

预热要求 400 点均有新 GOOD 历史、Redis 的 400 个尝试时间均推进，1 号电表最新值接口返回 200。之后以单调时钟计满 86,400 秒。第 6 小时使 3 号电表掉线，第 18 小时使其间歇超时，各 30 秒。按模拟器实际切换时间统计故障期的失败、其他设备成功数及恢复后首轮成功耗时。

**进度和报告**　可随时在仓库根目录查看最近一次正式运行。

```powershell
$run = (Get-ChildItem .week07-runs -Directory -Filter '*-24h' | Sort-Object Name -Descending | Select-Object -First 1).FullName
Get-Content -Encoding utf8 "$run/status.json"
Get-Content -Encoding utf8 "$run/resources.csv" -Tail 5
```

- `status.json` 记录进程、统计窗口、故障计划和心跳。`resources.csv` 首分钟后每分钟追加 Java 工作集、线程数、轮次、失败、在线数、队列峰值和丢弃数。心跳长时间未更新时核对进程和日志，断电后状态文件可能仍显示运行中。
- 到期先关闭后端以排空队列，再停止模拟器。脚本生成 `report.md`、`summary.csv`、`devices.csv`、`timeline.csv`、`faults.csv` 和 `points.csv`。按原始采集时间的左闭右开窗口对账，故障退避跳过的轮次与历史写入差额分开看。预热及结束后数据不计入报告，演示库保留全部历史。
- 如需提前终止，在对应运行目录创建空文件 `STOP`。脚本关闭本次进程并标记中断。中断的运行不能计作完整长跑。若已满 24 小时但对账失败，检查 `error.log`，恢复连接后用 `& $python -X utf8 simulator/week07_soak.py --report $run` 重算。

### 7.7 资源与慢任务分析

[分析报告](docs/week07-analysis.md)覆盖线程、连接、慢采集、历史表增长和内存。24 小时中有 28 次执行达到 1 秒，15 次达到 5 秒。隔离补测期间，5 个采集线程同时等待 MySQL 连接，240 次触发中 55 次被合并。原长跑的两项未通过检查仍记录在 [7.6 报告](docs/week07-report.md)中。

**复算**　在仓库根目录选择已完成的正式长跑目录。第一条分析命令仅使用本地数据。需要核对历史增长时加 `--database`，会按[只读 SQL](sql/acceptance/week07-07.sql)扫描演示库，整表空间统计取执行时快照。

```powershell
$python = (Resolve-Path .\simulator\.venv\Scripts\python.exe).Path
$run = '.week07-runs/20261227-221414-24h'
& $python -X utf8 simulator/week07_analysis.py $run
& $python -X utf8 simulator/week07_analysis.py $run --database
```

结果保存在该运行目录的 `analysis/` 下。每小时统计以预热结束时间为起点，`hourly.csv` 给出资源分布和采集分位数，`slow.csv` 列出耗时至少 1 秒的所有尝试。数据库模式另生成 `table.csv` 和 `growth.csv`。后续长跑的 `resources.csv` 增加 Java 进程到 MySQL、Redis 和模拟电表的已建立 TCP 连接数。旧数据的采样数为 0，连接数留空。

**连接补测**　按 7.6 准备 Windows 环境、依赖和后端 JAR，确认 JDK 的 `jcmd` 可用且无其他演示库采集实例。在仓库根目录执行下列命令。脚本启动独立电表和后端，60 秒内仅暂停本次进程的 MySQL 转发 19 秒，共享数据库继续运行。会在演示库写入新的采集历史，使用独立的 `*-probe` 目录保存 TCP 采样、线程转储和逐任务统计。补测不会更新长跑验收结论。

```powershell
& $python -X utf8 simulator/week07_probe.py
& $python -X utf8 -m unittest discover -s simulator -p "test_*.py"
```

## 第 6 周告警与命令数据模型

6.1 新增三张 InnoDB 表及对应的实体、Mapper 和 Service。脚本不写入示例数据。6.2 已接入自动采集，6.5 提供默认关闭写权限的本机模拟控制接口。

| 表 | 约束与查询 |
| --- | --- |
| [iot_alarm_rule](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/service/IotAlarmRuleService.java) | 按点位查询启用规则。上限规则 `>` 的恢复值须低于触发值，下限规则 `<` 则相反。例如温度超过 80 ℃ 触发，降至 75 ℃ 或以下恢复。 |
| [iot_alarm_event](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/service/IotAlarmEventService.java) | 活动时生成列 `active_rule_id` 等于规则 ID，唯一索引阻止重复登记。恢复后该列变为 NULL，同一规则可保留多次恢复记录。 |
| [iot_device_command](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/service/IotDeviceCommandService.java) | `request_id` 全局唯一、区分大小写。登记时默认为 `PENDING`。成功、失败、拒绝或结果未知均须记录响应或原因及完成时间。 |

事件状态只区分 `ACTIVE` 和 `RECOVERED`。人工确认同时填写 `acknowledged_by` 和 `acknowledged_at`，确认后仍可查询到尚未恢复的事件。业务时间按北京时间保留毫秒，创建和更新时间由 MySQL 维护。规则阈值、事件读数和命令目标值使用 `DECIMAL(65, 30)`，适用于本周的模拟温度数据。

在已升级的 MySQL 开发库运行 [AlarmCommandModelIT](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/AlarmCommandModelIT.java) 可验证以上约束。测试禁用自动采集，事务结束后回滚，自增序号会前移。无需启动 Redis 或模拟器。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=AlarmCommandModelIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

### 6.2 告警状态机

[告警判定服务](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/service/AlarmEvaluationService.java) 直接处理自动采集交付的样本。每条启用规则独立判定，首个越界样本立即触发。手动试读、手动执行任务和页面刷新均不触发告警。

下表以温度上限 80 ℃、恢复值 75 ℃ 为例。下限规则方向相反，例如低于 10 ℃ 触发，达到 15 ℃ 恢复。

| 当前状态 | 输入 | 判定结果 |
| --- | --- | --- |
| 无活动事件 | 80 ℃ 或以下 | 保持正常 |
| 无活动事件 | 超过 80 ℃ | 新建 `ACTIVE` 事件，保存触发值、采集时间和告警级别 |
| 活动，含已确认 | 高于 75 ℃ | 保留同一事件及首次触发信息，不重复登记 |
| 活动，含已确认 | 75 ℃ 或以下 | 原事件变为 `RECOVERED`，记录恢复值和采集时间，保留人工确认信息 |
| 已恢复 | 再次超过 80 ℃ | 新建事件，保留之前的历史 |
| 任意 | 采集失败、布尔值、停采或规则停用 | 不触发、不恢复，不推进判定时间 |

只处理 `GOOD` 数值样本。超出告警表定点数精度的读数会记录警告并跳过，历史仍保留原值。每条规则按交付顺序处理，采集时间必须晚于 `last_evaluated_at`，同一毫秒以先到的有效读数为准。即使事件未变化，判定时间也会推进，因此规则的 `update_time` 也可能随采集刷新。

一次交付在同一 MySQL 事务中锁定相关规则，批量查询活动事件，写入事件和判定时间。服务重启后，下一次有效采集直接沿用数据库中的状态。事务失败时整批告警变更回滚并记录异常，后续轮次继续判定，本轮不自动补算。

在仓库根目录执行以下测试。第一条是[阈值边界单测](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/AlarmTransitionTest.java)。第二条需要已升级的 MySQL 开发库。[状态转换测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/AlarmEvaluationIT.java)在事务内回滚。[重启测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/AlarmRestartIT.java)用模拟读数驱动真实调度器，先后启动两个 Spring 上下文，验证活动事件延续和并发重复交付，结束后清理测试规则及事件。两项测试均无需外部模拟器或 Redis。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=AlarmTransitionTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=AlarmEvaluationIT,AlarmRestartIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

### 6.3 告警查询与人工确认

启动服务和[管理端](#第-5-周管理端)后，进入侧栏的[告警事件](http://127.0.0.1:35172/alarms)，或从设备详情进入该设备的告警列表。可组合筛选“活动中 / 已恢复”和“未确认 / 已确认”。列表手动刷新，触发、恢复和确认时间直接显示接口原文。规则、设备和点位名称及单位取自当前配置，配置删除后仍可凭 ID 查阅事件。

确认表示值班员已知悉，活动中的告警仍需等采集值达到恢复阈值才能恢复。已恢复的事件也能补确认。当前为本机模拟环境，确认人由值班员手工填写，未经登录认证。查询和确认均不向设备发送指令。

[告警接口](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/controller/AlarmController.java)可通过 [week06-openapi.yaml](docs/week06-openapi.yaml) 导入 Apifox。

| 方法与路径 | 约定 |
| --- | --- |
| `GET /api/alarms` | 可选 `deviceId`、`pointId`、`status`（`ACTIVE` 或 `RECOVERED`）、`acknowledged`（`true` 或 `false`）。默认 `page=1&size=20`，每页最多 100 条，按触发时间和事件 ID 倒序。 |
| `POST /api/alarms/{id}/acknowledge` | 请求体示例 `{"acknowledgedBy":"王芳"}`。确认人不能为空或全为空白，最长 100 个字符。确认成功及同名重试均返回 204，保留第一次确认时间。事件不存在返回 404，其他人已确认或触发时间晚于服务器时间返回 409。 |

返回的 `status` 表示告警状态，`acknowledgedAt` 为空表示未确认。只有首次提交会写入确认人和服务器当前北京时间。查询、刷新和取消确认弹窗均不写库。

以下命令分别执行[控制器校验测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/controller/AlarmControllerTest.java)、[MySQL 接口测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/AlarmApiIT.java)和[告警页面测试](frontend/src/views/alarms.test.ts)。接口测试需已升级的 MySQL 开发库，禁用自动采集并回滚测试数据，自增序号会前移。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=AlarmControllerTest,AlarmApiIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
Set-Location frontend
corepack pnpm exec vitest run src/views/alarms.test.ts
```

### 6.4 本机温控器与 FC06 写入

[温控器模拟器](simulator/week06_temperature.py) 独立监听 `127.0.0.1:15601`，Unit ID 为 1。两个保持寄存器均按零基地址、UINT16、ABCD、比例 0.1、偏移 0 解码，重启时恢复为 25.0 ℃。

| 地址 | 演示点位 ID | 含义 | 操作 |
| --- | --- | --- | --- |
| 0 | 660011 | 实测温度，按每秒 10 ℃ 向设定值变化，到达后保持 | 只读，FC03 |
| 1 | 660012 | 温度设定值，10.0 至 90.0 ℃，步长 0.1 ℃ | FC03 读取，FC06 单个写入 |

[TemperatureSimulator.writeAndVerify](backend/iot-protocol/src/main/java/com/maxqiu/iotlab/protocol/TemperatureSimulator.java) 只接受目标温度和超时，写入地址固定为 1。先校验范围和精度，再在同一条短连接上校验 FC06 回显和 FC03 读回。只读采集接口保持不变。写入超时或读回不符均不自动重发。服务端通过 [6.5 受控写入与命令审计](#65-受控写入与命令审计) 调用该入口。

例如 85.5 ℃ 对应整数 855，即 `03 57`。下表列出不含 MBAP 报头的 PDU。FC03 读回确认的是设定值，实测温度需要另读地址 0。驱动的回显校验和模拟器的写入限制见[协议实现决策](docs/decisions.md)。

| 操作 | 请求 | 正常响应 |
| --- | --- | --- |
| FC06 写入地址 1 | `06 00 01 03 57` | `06 00 01 03 57` |
| FC03 读回地址 1 | `03 00 01 00 01` | `03 02 03 57` |

**独立验证**　在仓库根目录执行。前两条命令使用临时回环端口，分别验证模拟器拒绝非法写入、Java 客户端处理错误回显和读回不符。第三条启动本机模拟器，保持该终端运行。

```powershell
& .\simulator\.venv\Scripts\python.exe simulator/test_week06_temperature.py -v
mvn -f backend/pom.xml -B -ntp -pl iot-protocol "-Dtest=ModbusReaderTest" test
& .\simulator\.venv\Scripts\python.exe simulator/week06_temperature.py
```

在另一终端显式运行[温控器集成测试](backend/iot-protocol/src/test/java/com/maxqiu/iotlab/protocol/TemperatureSimulatorIT.java)。确认该端口由上述模拟器独占，测试期间避免其他写入。测试先检查两项初始读数，再写入 85.5 ℃，等实测值达到目标后保持两秒，最后写回 25.0 ℃ 并核对降温。正常约需 15 秒，无需 Spring Boot、MySQL 或 Redis。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-protocol "-Dtest=TemperatureSimulatorIT" test
```

**联调告警**　如需观察告警，在运行上述集成测试前先启动自动采集。使用已升级的 `iot_lab` 复制表结构，在独立空库执行一次 [week06-demo.sql](sql/demo/week06-demo.sql)，固定设备和任务 ID 均为 66001。

```sql
CREATE DATABASE iot_lab_week06 CHARACTER SET utf8mb4;
CREATE TABLE iot_lab_week06.iot_device LIKE iot_lab.iot_device;
CREATE TABLE iot_lab_week06.iot_collect_task LIKE iot_lab.iot_collect_task;
CREATE TABLE iot_lab_week06.iot_point LIKE iot_lab.iot_point;
CREATE TABLE iot_lab_week06.iot_point_history LIKE iot_lab.iot_point_history;
CREATE TABLE iot_lab_week06.iot_alarm_rule LIKE iot_lab.iot_alarm_rule;
CREATE TABLE iot_lab_week06.iot_alarm_event LIKE iot_lab.iot_alarm_event;
CREATE TABLE iot_lab_week06.iot_device_command LIKE iot_lab.iot_device_command;
```

确认 Redis 15 号库空闲，或换用其他独立逻辑库。以下命令按项目默认 MySQL 主机和端口启动服务。启动后先确认 `GET /api/devices/66001/latest` 的两个点位均为 25.0 ℃、质量为 GOOD，再运行集成测试。通过 `GET /api/alarms?deviceId=66001` 或[告警页面](http://127.0.0.1:35172/alarms?deviceId=66001)查看事件。

```powershell
mvn -f backend/pom.xml -B -ntp verify
$env:SPRING_DATASOURCE_URL = 'jdbc:mysql://mysql:3306/iot_lab_week06?useSSL=false&connectionTimeZone=%2B08:00&forceConnectionTimeZoneToSession=true&allowPublicKeyRetrieval=true'
$env:SPRING_DATA_REDIS_DATABASE = '15'
java -jar backend/iot-server/target/iot-server-0.0.1-SNAPSHOT.jar --server.address=127.0.0.1
```

2026-12-24 联调时每秒读取两个寄存器，共记录 96 条 GOOD 样本。实测温度在 03:37:20.459 UTC 达到 85.5 ℃，触发一次上限告警。降至 75.4 ℃ 时仍保持活动，03:37:24.459 UTC 采得 65.4 ℃ 后恢复。两个点位最后均为 25.0 ℃。触发和恢复时间取自采集样本，具体读数随轮询时刻变化。验证结束后先停止服务，再停止模拟器。

### 6.5 受控写入与命令审计

[命令接口](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/controller/DeviceCommandController.java)只供隔离的本机实验使用。默认没有操作者和令牌，写权限关闭。服务端将一个专用 Bearer 令牌关联到一个操作者。告警确认人、请求体中的姓名和管理页面都不能授予写权限。

按 [6.4](#64-本机温控器与-fc06-写入) 准备独立演示库和本机模拟器。需要手动写入时，先停止原服务，在 PowerShell 7.1 及以上版本运行以下命令。为本次实验生成独立的随机令牌，通过隐藏输入提供，不要把它放入仓库、前端或共享的 Apifox 环境。

```powershell
$env:SPRING_DATASOURCE_URL = 'jdbc:mysql://mysql:3306/iot_lab_week06?useSSL=false&connectionTimeZone=%2B08:00&forceConnectionTimeZoneToSession=true&allowPublicKeyRetrieval=true'
$env:IOT_CONTROL_USERNAME = Read-Host '操作者姓名'
$env:IOT_CONTROL_TOKEN = Read-Host '本次实验的随机令牌' -MaskInput
$env:IOT_CONTROL_WRITABLE = 'true'
try {
    java -jar backend/iot-server/target/iot-server-0.0.1-SNAPSHOT.jar --server.address=127.0.0.1 --iot.collection.enabled=false
} finally {
    Remove-Item Env:IOT_CONTROL_TOKEN, Env:IOT_CONTROL_USERNAME, Env:IOT_CONTROL_WRITABLE
}
```

将 [OpenAPI](docs/week06-openapi.yaml) 导入 Apifox，选择 `POST /api/devices/66001/commands`，在 Bearer Token 栏填入同一令牌。每条新命令生成独立的 UUID，重试时保留原值。

```json
{
    "requestId": "62b586ac-80a1-44ca-8739-a39d4183b844",
    "pointId": 660012,
    "targetValue": 35.5
}
```

[白名单检查](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/service/SimulatorWritePolicy.java)在设备锁内重新读取配置。只允许已启用的 `TEMP_SIM_01`（66001，`127.0.0.1:15601`，Unit ID 1）及其已启用、可写的 `SETPOINT`（660012）。要求 FC03 地址 1、UINT16、ABCD、比例 0.1、偏移 0、单位 ℃。目标温度为 10.0 至 90.0 ℃，步长 0.1 ℃。使用所属采集任务的超时，独立短连接只执行一次 FC06 和一次 FC03，不使用采集重试次数。

| HTTP | 处理结果 |
| --- | --- |
| 400 | 路径、字段格式或数值存储精度不符，未登记命令 |
| 401 / 403 | 未认证或无写权限。首次使用的标识记为 `REJECTED`，未认证时发起人为空 |
| 409 | 标识已被其他操作者或不同参数占用，原记录不变 |
| 422 | `REJECTED`，白名单、配置或目标值校验失败，未发包 |
| 202 | `PENDING`，已有相同命令，尚无最终回执 |
| 200 | `SUCCESS`，写回显和读回值均已校验 |
| 502 | `FAILED` 表示连接失败或设备明确拒绝写入。超时、异常回显或读回失败记为 `UNKNOWN` |

[命令服务](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/service/DeviceCommandService.java)先独立提交 `PENDING`，再访问模拟器，最后按原状态更新结果。相同发起人、设备、点位和数值用同一标识重试只查询原记录。拒绝也会占用标识。若写入后进程中断或回执落库失败，记录可能停留在 `PENDING`。对长时间未结束或 `UNKNOWN` 的命令，先人工核实模拟器日志和设定值，避免更换标识盲目重发。

```sql
SELECT request_id, device_id, point_id, target_value, requested_by, requested_at,
       status, response, completed_at
FROM iot_lab_week06.iot_device_command
ORDER BY id DESC LIMIT 10;
```

[MySQL 接口测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/DeviceCommandApiIT.java)替换设备通信，结束后只清理本次创建的记录。[模拟器测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/DeviceCommandSimulatorIT.java)使用 Spring MVC、独立演示库和真实回环连接，无需另启服务。先确认模拟器刚启动且设定值为 25.0 ℃，测试期间不要让其他客户端写入。该测试保留审计记录，12 个并发请求及后续重试应只在模拟器终端新增一条 FC06 日志。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=DeviceCommandApiIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
$env:SPRING_DATASOURCE_URL = 'jdbc:mysql://mysql:3306/iot_lab_week06?useSSL=false&connectionTimeZone=%2B08:00&forceConnectionTimeZoneToSession=true&allowPublicKeyRetrieval=true'
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=DeviceCommandSimulatorIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

### 6.6 告警与写入联调验收

[验收报告](docs/week06-report.md)附 [HTTP 联调日志](docs/week06/acceptance.log)、[模拟器日志](docs/week06/simulator.log)和 [MySQL 对账结果](docs/week06/mysql.tsv)。12 个并发升温请求只产生一次 FC06，9 个被拒绝的命令均未调用写入入口。连续 3 个超限样本只触发一条事件，人工确认后降至 78 ℃ 仍保持活动，达到 75 ℃ 时恢复。

按 [6.4](#64-本机温控器与-fc06-写入) 准备独立演示库、空闲的 Redis 逻辑库和初始为 25.0 ℃ 的模拟器。只启动模拟器，关闭其他访问演示库和模拟器的服务。然后从仓库根目录执行以下命令。[验收测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/Week06AcceptanceIT.java)自行启动回环 HTTP 服务并生成临时令牌。它会短暂关闭再恢复设定点的可写标志，依次写入 85.5、78.0、75.0、25.0 ℃，保留数据库审计、告警和历史样本。

```powershell
$env:SPRING_DATASOURCE_URL = 'jdbc:mysql://mysql:3306/iot_lab_week06?useSSL=false&connectionTimeZone=%2B08:00&forceConnectionTimeZoneToSession=true&allowPublicKeyRetrieval=true'
$env:SPRING_DATA_REDIS_DATABASE = '15'
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=Week06AcceptanceIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

请核对 `Tests run: 1` 且 `Skipped: 0`。缺少指定演示库 URL 或非零 Redis 库号时会跳过测试。用 [week06-acceptance.sql](sql/acceptance/week06-acceptance.sql) 查询命令、事件和逐轮读数。重复运行时查询会包含前几次的记录。

## 第 5 周管理端

管理端直接展示 HTTP 接口和 WebSocket 返回的时间字符串，保留三位毫秒，不附加时区名称。空值用 `—` 占位。历史查询把输入框的日期和时间整理成 `yyyy-MM-dd HH:mm:ss.SSS`，不换算时区。历史曲线把采集时间和横轴边界的原始字符串直接交给 ECharts。页面不解析时间字符串。

“最近一小时”和“上次刷新”取自浏览器本地时钟。浏览器与服务端使用相同的本地时区时，快捷查询范围与服务端记录一致。两者时区不同时，可直接按服务端记录输入起止时间。

第 5 周已通过[五台电表联调验收](docs/week05-report.md)。报告包含演示启动步骤、页面截图、设备离线与恢复时间线、浏览器重连结果以及历史记录对账。

[管理端](frontend/) 使用 Vue 3、TypeScript、Vite、Element Plus 和 Pinia。开发环境使用 Node.js 24，`package.json` 固定 pnpm 版本。以下命令从仓库根目录执行，已安装 pnpm 时可直接用 `pnpm` 代替 `corepack pnpm`。

```powershell
Set-Location frontend
corepack pnpm install --frozen-lockfile
corepack pnpm dev
```

打开 [设备总览](http://127.0.0.1:35172/devices) 或 [采集任务](http://127.0.0.1:35172/collect-tasks)。点击设备名称进入[设备详情](#设备详情与点位最新值)。总览和详情通过 [WebSocket 接收实时快照](#实时推送与断线重连)，保留 GET 查询和手动刷新，搜索在浏览器本地完成。启用状态来自配置，不代表设备在线。

开发服务器仅监听本机，端口被占用时会报错。[Vite 代理](frontend/vite.config.ts) 将 `/api` 和 `/ws` 转发到 `http://127.0.0.1:8080`。修改目标地址可在 `frontend/.env.development.local` 中设置 `VITE_API_TARGET` 并重启前端。部署时两个路径需同源转发，`/ws` 支持 WebSocket 升级并保留原始 Host 和 Origin，页面路由回退到 `index.html`。

查看真实配置需先准备 MySQL 并[启动服务端](#使用-apifox-手动采集)。只查配置时可在后端启动参数中加入 `--iot.collection.enabled=false`，避免自动轮询。当前页面未接入登录和设备控制，运行时请保持本机隔离。前端只读模式不限制其他客户端对后端接口的访问。

在 `frontend` 下执行以下检查。构建包含 Vue 和 Vite 配置的类型检查。接口测试使用模拟响应，无需连接数据库。

```powershell
corepack pnpm test
corepack pnpm lint
corepack pnpm format:check
corepack pnpm build
```

### 设备详情与点位最新值

从设备总览点击名称，或直接打开 [1 号电表](http://127.0.0.1:35172/devices/1)。进入详情和点击“刷新”会并行查询 `/api/devices/{id}`、`/api/devices/{id}/points` 和 `/api/devices/{id}/latest`，按点位 ID 合并结果。页面不会触发采集。收到新快照后，仍在途的旧 HTTP 响应会被丢弃。

- 可按点位名称、编码和质量筛选。点开行首箭头可查看任务、字节序、比例、偏移量、单位和读写属性。地址从 0 开始。
- “最新有效值”保留数值 0 和布尔值 false。时间列上行为有效值更新时间，下行为最近一次采集尝试时间，均保留接口返回的毫秒。
- 正常、失败、过期对应服务端的 GOOD、BAD、STALE。失败或过期时，保留的读数标为“上次有效值”。最近尝试失败时显示原因，即使读数已过期也保留提示。
- 从未收到样本的点位显示“未采集”。HTTP 最新值查询失败时显示错误并清空旧读数，仍可查看点位配置。恢复后会自动接收下一帧，也可点击“刷新”重试。

### 点位历史曲线

在设备详情点击点位名称或“历史曲线”进入[电压历史示例](http://127.0.0.1:35172/devices/1/history?point=101)。页面只查询当前设备的点位。默认最近 1 小时，可选择 15 分钟、6 小时、24 小时或输入起止时间后查询。时间范围包含开始，不含结束。拖动图下方的滑块可缩放，悬停查看样本的原始采集时间和读数。

| 图中标记 | 含义 |
| --- | --- |
| 蓝色 | 数值型点位绘制折线，布尔型点位绘制阶梯线。未分配采集任务的点位只显示采样点 |
| 红色菱形 | 本次采集失败，曲线断开。标记在图底，不表示数值为零。展开“查看失败记录”可核对时间、失败类型及原因 |

图表只绘制实际返回的记录。相邻有效样本之间即使间隔较长，折线仍会连接两点。连线不代表期间持续采集。

页面通过 [历史查询接口](#get-apipointsidhistory) 按每页 1,000 条读取原始记录，每段最多 5,000 条，先加载最新一段。段内按时间正序绘制，切换分段时保持查询起止时间固定。分页期间发现总数变化或段内重复样本时，页面提示重新查询。切换点位会取消旧请求，空结果与查询错误单独提示。

### 实时推送与断线重连

浏览器按页面协议选择同源 `ws` 或 `wss`。每条连接只订阅一个页面，客户端无需发送消息。通道只读，拒绝无效订阅参数和客户端命令。

| 连接路径 | JSON 消息内容 |
| --- | --- |
| `/ws/telemetry` | `type=overview`，`devices` 与设备列表接口一致 |
| `/ws/telemetry?deviceId=1` | `type=device`，包含指定设备的 `device`、完整点位配置 `points` 及同序的最新值 `latest` |
| 任一连接查询失败 | `type=error`，`message` 给出提示。服务端下轮继续查询 |

[服务端](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/websocket/TelemetryWebSocketHandler.java)每秒按订阅分组查询一次，同一设备共享结果。无订阅时不查库，已有查询未完成或客户端仍在写入时跳过本轮。快照复用最新值接口的过期判断，采集停止后仍能变为 STALE。小于一秒的多次采集可能合并展示，查看逐条样本请使用历史曲线。

[浏览器](frontend/src/composables/use-telemetry.ts)在连接关闭、出错或连续 6 秒未收到有效消息时提示数据可能已失效，原 GOOD 读数显示“实时性未知”。重试间隔从 1 秒逐次翻倍，最长 30 秒。收到新的完整快照后恢复实时展示。切换设备或离开页面会关闭旧连接并取消重试。连接状态、设备通信状态、点位质量分别展示。

验证重连时保持详情页打开，停止并重新启动后端。无需刷新页面，确认出现断线提示，随后回到“实时更新中”，上次刷新时间继续前进。开发库只读联调可用 `--iot.collection.enabled=false`。自动化测试覆盖共享查询、失效与恢复、旧连接隔离和迟到响应。

### 设备运行状态

[设备列表及详情接口](docs/week02-openapi.yaml)返回最近一次 Modbus 读取的通信结果。设备总览直接展示接口时间，第一行是最近成功采集，第二行是最近有效响应。页面刷新只查库。无新读取时保留上次结果，判断读数是否过期仍以点位的 `quality` 为准。

| 读取结果 | 通信状态 | 时间与错误 |
| --- | --- | --- |
| 新建、启停 | UNKNOWN | 清除失败次数和错误，启停保留原时间 |
| 有效响应且成功解码 | ONLINE | 更新 `lastSeenAt` 和 `lastSuccessAt`，失败次数归零，清除 `lastError` |
| 合法异常帧或响应合法但解码失败 | ONLINE | 仅更新 `lastSeenAt`，清除通信错误，点位失败单独报告 |
| 建连失败、超时、通信中断、响应长度错误 | OFFLINE | 保留此前时间，`consecutiveFailureCount` 加一，记录错误类型和原因 |

自动采集（含每次重试）、手动执行和启用设备的单点试读均参与统计。同一次尝试最多计一次失败。先读到有效帧再超时时，保留本次已取得的时间，连续失败从 1 开始。TCP 握手、停用设备的诊断、纯配置错误和退避跳过均不更新状态。自动采集仍只交付最后一次尝试的样本。

通过接口改名保留状态，切换主机、端口或 Unit ID 时清空原时间并重置状态。每次读取结束在设备锁内局部更新一次，校验连接版本，避免改址后旧请求写回。状态写入异常会记日志，不改变采集结果或重试决定。

在完成[数据库升级](#mysql-建表与升级)的隔离开发库运行 [DeviceStatusIT](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/DeviceStatusIT.java)。测试使用本机临时端口的 FC03 电表和 Spring MVC，核对超时、连续失败、恢复以及配置切换，结束后回滚，MySQL 自增序号会前移。无需启动 Redis 或外部模拟器。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=DeviceStatusIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

## 读取模拟电表

在第一个终端启动[模拟器](simulator/server.py)，保持运行。它监听 `127.0.0.1:1502`，Unit ID 为 1。联调结束后按 `Ctrl+C` 停止。

```powershell
& .\simulator\.venv\Scripts\python.exe .\simulator\server.py
```

在第二个终端任选以下命令。两种方式都无需启动 Web 服务或 MySQL。

```powershell
# 第 1 周 · 原生 Socket 示例
mvn -f backend/pom.xml -pl week01-modbus-demo compile exec:java

# 第 2 周 · modbus-tcp 联调测试
mvn -f backend/pom.xml -B -ntp -pl iot-protocol "-Dtest=ModbusTcpMeterIT" test
```

正常读取时，地址 0 和 1 返回 `08 9D 02 0B`。[联调测试](backend/iot-protocol/src/test/java/com/maxqiu/iotlab/protocol/ModbusTcpMeterIT.java)先核对原始字节，再分别换算为 220.5 V 和 5.23 A，并验证越界读取时的异常码 `02`。

## 单点解码

[RegisterDecoder](backend/iot-protocol/src/main/java/com/maxqiu/iotlab/protocol/RegisterDecoder.java) 接收单个点位的数据字节。批量响应需要先按点位切分。数值点位用 `decodeNumber` 返回 `BigDecimal`，传入比例和偏移量时按 `解码值 × 比例 + 偏移量` 换算。单个线圈或离散输入用 `decodeBoolean` 读取数据字节的最低位。

| 类型 | 设备返回的字节 | 顺序 | 比例 | 偏移量 | 期望结果或失败原因 |
| --- | --- | --- | --- | --- | --- |
| UINT16 | `08 9D` | ABCD | 0.1 | 0 | 220.5 V |
| INT16 | `FF 9C` | ABCD | 0.1 | 0 | −10.0 ℃ |
| UINT32 | `E2 40 00 01` | CDAB | 0.01 | 0 | 1234.56 kWh |
| FLOAT32 | `00 00 41 CC` | CDAB | 1 | 0 | 25.5 |
| BOOL | `01` | — | — | — | `true` |
| UINT32 | `00 01` | ABCD | 1 | 0 | 只有 2 字节，缺少一个寄存器 |
| FLOAT32 | `7F C0 00 00` | ABCD | 1 | 0 | NaN，拒绝作为测量值 |

单寄存器统一用 ABCD 表示高字节在前。双寄存器的顺序以设备手册为准，顺序配错时仍可能得到合法数值。更多样例见[解码器单元测试](backend/iot-protocol/src/test/java/com/maxqiu/iotlab/protocol/RegisterDecoderTest.java)。

## 批量读取

执行 `POST /api/collect-tasks/10/execute` 时，[BatchReadPlanner](backend/iot-protocol/src/main/java/com/maxqiu/iotlab/protocol/BatchReadPlanner.java) 把示例电表的两个 FC03 点位合为一块。请求 PDU 为 `03 00 00 00 02`，响应 PDU 为 `03 04 08 9D 02 0B`。去掉功能码和字节计数后，按点位相对块起点的偏移切分数据，再交给单点解码器。

| 点位 | 寄存器地址 | 块内字节偏移 | rawHex | 工程值 |
| --- | --- | --- | --- | --- |
| 电压 | 0 | 0 | `08 9D` | 220.5 V |
| 电流 | 1 | 2 | `02 0B` | 5.23 A |

- 同一设备、同一任务内，按功能码分组后合并相邻或重叠的地址。遇到空洞就开始新块，避免读取未配置的地址。返回结果仍按点位地址和 ID 排序。
- FC03、FC04 每块最多 125 个寄存器。若只剩一个寄存器的空间，双寄存器点位整体移到下一块。相同地址的多个点位各自解码。
- FC01、FC02 每块最多 2000 位。首地址对应首字节最低位，每个 BOOL 点位还原为 `00` 或 `01`。响应数据长度与块大小不符时整轮失败。协议约定见[Modbus 应用协议第 6.1–6.4 节](docs/modbusprotocolspecification.pdf)。

运行[规划器测试](backend/iot-protocol/src/test/java/com/maxqiu/iotlab/protocol/BatchReadPlannerTest.java)和[手动采集报文测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/MeterReadServiceTest.java)即可复现。后者在本机临时端口校验电压和电流只发一次 FC03，另一个 FC04 点位单独请求。无需 MySQL 或外部模拟器。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=BatchReadPlannerTest,MeterReadServiceTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

## 协议客户端

[MeterReadService](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/service/MeterReadService.java) 校验任务和点位配置，再由设备会话管理器选择连接。[Spring 配置](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/config/ProtocolClientConfiguration.java) 用 `ModbusReader::new` 注册工厂。应用启动时只创建工厂，调用 [ProtocolClientFactory.open](backend/iot-protocol/src/main/java/com/maxqiu/iotlab/protocol/ProtocolClientFactory.java) 时才按设备地址、端口、Unit ID 和超时时间创建 [ModbusReader](backend/iot-protocol/src/main/java/com/maxqiu/iotlab/protocol/ModbusReader.java)。

[ProtocolClient](backend/iot-protocol/src/main/java/com/maxqiu/iotlab/protocol/ProtocolClient.java) 当前面向 Modbus 只读操作。连接测试在握手成功后直接关闭客户端。单点试读调用 `read(ModbusReadSpec)`，任务采集在同一连接上逐块调用 `read(ReadBlock)`。两者都返回原始数据字节，点位解码规则由调用方应用。

[ProtocolException](backend/iot-protocol/src/main/java/com/maxqiu/iotlab/protocol/ProtocolException.java) 保留驱动异常链。超时返回 HTTP 504，建连失败、设备异常响应、响应长度错误和其他通信失败返回 HTTP 502。设备异常响应保留功能码和异常码，便于区分地址错误与网络故障。

## 长连接管理

[DeviceSessionManager](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/service/DeviceSessionManager.java) 按设备 ID 管理连接。连接测试、单点试读和整轮采集共用设备锁。同一台设备的一轮采集结束后，下一次操作才能访问该设备。不同设备可以并行通信。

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

使用本机临时端口运行[会话并发测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/DeviceSessionManagerTest.java)和 [TCP 读写测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/MeterReadServiceTest.java)。后者用一次 TCP 握手完成两轮采集，并模拟请求发出后设备断线、下一轮重新连接。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=DeviceSessionManagerTest,MeterReadServiceTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

另可在已建表的 MySQL 开发库运行[设备变更集成测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/DeviceSessionIT.java)。该测试会提交临时设备的新增、修改和删除事务，验证回滚、改名、切换 Unit ID、停用和删除对真实 TCP 连接的影响。测试结束会清理临时设备，自增序号会前移。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=DeviceSessionIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

## 动态采集调度

先完成 [MySQL 建表与升级](#mysql-建表与升级)。配置好 [Redis 最新值](#redis-最新值与新鲜度)并启动[模拟电表](#读取模拟电表)，再执行以下命令。默认任务 10 每秒采集一次，开启 DEBUG 日志可以看到任务开始时间、耗时、点位值和触发合并记录。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am package
java -jar .\backend\iot-server\target\iot-server-0.0.1-SNAPSHOT.jar --server.address=127.0.0.1 --logging.level.com.maxqiu.iotlab.server.service.CollectionScheduler=DEBUG --logging.level.com.maxqiu.iotlab.server.telemetry=DEBUG
```

[CollectionScheduler](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/service/CollectionScheduler.java) 启动时从数据库加载任务。设备和任务都启用、任务有至少一个同设备的启用点位、周期及超时均大于零时才注册。通过接口修改设备、点位或任务后，事务提交会触发异步刷新，回滚不触发刷新。定期核对还能发现直接写库的变化。查询失败时保留原定时任务，下次核对时重试。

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

[调度单元测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/CollectionSchedulerTest.java)无需数据库。[调度集成测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/CollectionSchedulerIT.java)需要已导入示例任务 10 的 MySQL 开发库，使用真实定时器和工作池，替换设备读取服务。测试提交并清理临时设备、任务及点位，自增序号会前移。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=CollectionSchedulerTest,CollectionSchedulerIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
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

[调度测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/CollectionSchedulerTest.java)用可控时钟验证上限、取消和恢复。[断线测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/MeterReadServiceTest.java)用本机 TCP 服务在第二个读取块断开连接，检查重试是否通过新连接完整重读。可用以下命令单独运行。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=CollectionSchedulerTest,MeterReadServiceTest,ModbusReaderTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

## 点位样本与数据质量

[ModbusSampleBatch](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/service/ModbusSampleBatch.java) 按点位判断质量。调度器在一轮结束后向 [PointSampleSink](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/telemetry/PointSampleSink.java) 交付一批不可修改的 [PointSample](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/telemetry/PointSample.java)，按点位地址、ID 排序。每次重试重新采集整轮，只交付最后一次尝试的结果。手动执行和单点试读仍通过 HTTP 返回原有结果，不进入样本流。

| 样本字段 | 含义 |
| --- | --- |
| `sampleId` | 每个样本独立的 UUID。后续重发同一样本应保留原 ID |
| `deviceId`、`pointId` | 设备和点位的数据库主键 |
| `value`、`raw` | 换算后的数值或布尔值，以及点位的十六进制原始字节。开关量按位拆成 `00` 或 `01` |
| `quality` | 本次有效为 `GOOD`，失败为 `BAD`。查询最新值时再按新鲜度判断 `STALE` |
| `collectedAt` | 北京时间（毫秒）。同一读取块共用收到响应的时刻，未收到响应时记录确认失败的时刻 |
| `failureType`、`failureReason` | 失败类别和具体原因。成功时两者均为空，失败时 `value` 为空 |

例如电压点位收到 `08 9D`，工程值为 `220.5`，质量为 `GOOD`。同一块内若另一个 FLOAT32 点位解出 NaN，只有该点位为 `BAD`，保留原始字节并标记 `DECODE`。

| 场景 | 自动采集的处理 |
| --- | --- |
| 单个点位配置无效 | 标记 `CONFIGURATION`，其余有效点位继续参与规划 |
| 设备明确返回异常码 | 整个请求块标记 `DEVICE_RESPONSE`，继续读其他块 |
| 响应长度错误、超时或通信中断 | 故障块分别标记 `INVALID_RESPONSE`、`TIMEOUT` 或 `COMMUNICATION`，后续未读点位标记 `NOT_READ`，保留本次已读取的结果 |
| 建连失败 | 所有需要访问设备的点位记录连接失败或超时。退避期间跳过的周期不生成样本 |

[TelemetryService](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/telemetry/TelemetryService.java) 在设备锁和调度锁之外先将最终样本交给[历史队列](#历史异步批量写入)，再依次更新 Redis 和执行[告警判定](#62-告警状态机)。历史 SQL 独立执行，Redis 和 MySQL 的可见时间可能不同。Redis 更新失败仍会判定告警，告警异常也不会引发设备重读。

使用示例 MySQL 配置并启动模拟电表后，运行[样本集成测试](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/PointSampleIT.java)。测试只注册任务 10，用有界队列接收两轮实际读数，核对电压、电流、原始值、质量、时间和样本 ID。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=PointSampleIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

## 第 4 周点位历史存储

[初始化脚本](sql/schema.sql)已创建 `iot_point_history`，服务启动时不会自动建表。启动[动态采集调度](#动态采集调度)后，可用以下 SQL 检查示例电压点位最近的读数。单点试读和手动执行任务不写历史。

```sql
SELECT sample_id, collected_at, numeric_value, numeric_text, boolean_value,
       raw_value, quality, failure_type, failure_reason
FROM iot_point_history
WHERE point_id = 101
ORDER BY collected_at DESC, id DESC
LIMIT 10;
```

[PointHistoryStore](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/telemetry/PointHistoryStore.java) 提供批量写入和点位查询，当前由 [IotPointHistoryService](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/service/IotPointHistoryService.java) 实现。

- `writeBatch` 每批使用一条 INSERT。重复的 `sample_id` 保留首次写入内容。迟到样本、同毫秒不同 ID 的样本分别保留。失败时工程值为空，保留失败类别、原因和已有原始字节。
- `findByPoint` 按北京时间区间 `[from, to)` 查询，按采集时间和主键降序，偏移量从 0 开始。联合索引为 `(point_id, collected_at, id)`。在固定数据集上翻页顺序稳定，查询期间插入迟到样本可能改变后续页的位置。
- `collected_at` 对应采集事件，写入和读回均显式使用北京时间。`create_time` 由 MySQL 维护。布尔值单独存储。数值优先写入 `DECIMAL(65, 30)`，超出范围或精度时用 `numeric_text` 保存原值。统计时需同时考虑这两列，仅聚合 `numeric_value` 会漏掉极端值。

### 历史异步批量写入

[HistoryBatchWriter](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/telemetry/HistoryBatchWriter.java) 用 `ArrayBlockingQueue` 接收多个采集线程提交的样本，单个 `iot-history-writer` 线程按入队顺序合批。多个设备、多个采集周期的样本可以放在同一批中。除重试次数允许为 0 外，其余配置均为正整数，默认值见 [HistoryProperties](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/properties/HistoryProperties.java)。

| 配置项 | 默认值 | 含义 |
| --- | ---: | --- |
| `iot.history.queue-capacity` | 10000 | 排队的样本条数，另有最多一批正在凑批或写入 |
| `iot.history.batch-size` | 200 | 每批最多写入的样本条数，达到即写 |
| `iot.history.max-wait-ms` | 1000 | 从批内首条样本入队起计算的最长凑批时间，单位毫秒 |
| `iot.history.retry-count` | 7 | 瞬时故障时每批额外尝试次数上限，0 关闭重试 |
| `iot.history.initial-backoff-ms` | 500 | 首次重试前的等待毫秒数 |
| `iot.history.max-backoff-ms` | 2000 | 等待间隔逐次翻倍的上限，不能小于初始间隔 |
| `iot.history.shutdown-timeout-ms` | 10000 | 正常关闭时等待历史线程结束的上限，单位毫秒 |

例如，首条样本入队后 800 ms 又来一条，若仍不足 200 条，最多再等约 200 ms 就发起写入。前一批占用写入线程时，新样本的等待时间照常累计。此上限只控制凑批等待，慢 SQL 仍会延迟入库。

- 队列满时保留已入队的样本，丢弃本次交付中放不下的剩余样本。瞬时写入故障按 [7.5](#75-存储降级有限重试与数据补偿) 重试，永久错误或重试耗尽后放弃该批，继续处理下一批。丢弃时记录条数和首条相关样本 ID。
- 正常关闭时先停止调度，等待采集工作池结束，再停止历史入队。正在退避的批次会被唤醒再试一次，剩余批次直接写入，不再等待重试。超过关闭期限会尝试中断历史线程，正在执行的数据库请求可能无法立即停止。进程崩溃或强制退出可能丢失尚未落库的数据。

### 历史存储测试

在仓库根目录运行以下测试。第一条命令无需 MySQL。第二条命令需要[当前表结构](#mysql-建表与升级)，无需另启模拟器。集成测试会推进数据库自增序号。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=HistoryBatchWriterTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=PointHistoryIT,CollectionHistoryIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

- [HistoryBatchWriterTest](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/telemetry/HistoryBatchWriterTest.java) 验证按条数和时间写入、队列满、写入异常及关闭处理。
- [PointHistoryIT](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/PointHistoryIT.java) 直接测试存储接口，检查批内和跨批去重、北京时间、迟到样本、同毫秒分页及类型还原，测试事务自动回滚。
- [CollectionHistoryIT](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/CollectionHistoryIT.java) 仅调度本次创建的任务，真实采集线程从本机 FC03 模拟电表读取 `08 9D`。每轮一个点位，批量设为 2 条，凑批上限为 30 秒，要求 8 秒内从 MySQL 查到两条独立的 `220.5 V`。测试会提交并清理自己的历史和配置，强制退出可能留下编码以 `W4_` 开头的测试设备和关联数据。

## Redis 最新值与新鲜度

服务默认连接 `redis:6379`，连接和命令超时均为 1 秒。可通过环境变量 `SPRING_DATA_REDIS_HOST`、`SPRING_DATA_REDIS_PORT` 和 `SPRING_DATA_REDIS_DATABASE` 指向自己的开发实例。认证可使用 `SPRING_DATA_REDIS_PASSWORD`，使用命名用户时还需 `SPRING_DATA_REDIS_USERNAME`。

开发环境密码直接配置在 [application.yml](backend/iot-server/src/main/resources/application.yml) 的 `spring.data.redis.password`，随源码和服务端 JAR 分发。其他环境通过 `SPRING_DATA_REDIS_PASSWORD` 覆盖，请勿复用开发密码。

[RedisLatestValueStore](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/telemetry/RedisLatestValueStore.java) 对每台设备执行一次 [Lua 脚本](backend/iot-server/src/main/resources/redis/update-latest.lua)，原子比较和更新本轮各点位的 Unix 毫秒时间戳。[键名](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/telemetry/RedisKeys.java)为 `iot:device:{id}:latest`，实际键如 `iot:device:1:latest`。Hash 字段用稳定的点位 ID，点位编码改名不影响关联。示例设备自动采集后，可在 Redis 客户端查看电压和电流。

```redis
HMGET iot:device:1:latest 101 102
```

每个字段各存一个 JSON 对象。时间戳与十进制数在 JSON 中按字符串保存，Java 读取后还原为毫秒整数和 `BigDecimal`，布尔值保留 `true` 或 `false`。

| 字段 | 更新规则 |
| --- | --- |
| `lastGoodAtMs`、`numericValue` 或 `booleanValue` | 收到更晚的成功样本才更新。失败保留旧值，从未成功时为空 |
| `lastAttemptAtMs`、`lastQuality`、`failureType`、`failureReason` | 收到更晚的尝试才更新，成功后清除失败信息 |

两组时间独立比较，同一组内同毫秒保留先到的样本。若先后收到第 1 秒的成功、第 3 秒的超时、第 2 秒的成功，最后有效值取第 2 秒的读数，最近尝试仍是第 3 秒的超时。

[TelemetryQueryService.latestForDevice](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/service/TelemetryQueryService.java) 按设备当前点位批量读取 Hash，使用数据库中的任务周期在查询时判断质量。HTTP 调用见[实时与历史查询接口](#实时与历史查询接口)。

- [新鲜度阈值](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/telemetry/LatestPointValue.java)为 **5 个采集周期**。从最后有效时间算起，恰好达到阈值仍返回最近的 `GOOD` 或 `BAD`，超过后展示 `STALE`。连续失败不会延长有效值寿命，退避期间无需新样本也能过期。
- 尚无样本时最新状态和展示质量均为空。只有失败记录时保留空值，按最近尝试时间判断 `BAD` 或 `STALE`。设备、点位、任务停用或缺少有效周期时，已有状态展示为 `STALE`。
- `STALE` 不回写 Redis 或历史表。Hash 不设置过期时间，设备查询只读取当前配置的点位，删除配置后不再展示旧字段。

在仓库根目录运行以下测试。第一条无需外部服务。第二条需要独立的 Redis 开发实例和已建表的 MySQL 开发库。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=LatestPointValueTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=RedisLatestValueIT,CollectionLatestIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

[RedisLatestValueIT](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/telemetry/RedisLatestValueIT.java) 验证乱序、并发、重复写入、布尔值和数值精度。[CollectionLatestIT](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/CollectionLatestIT.java) 使用本机模拟电表，核对超时、退避与恢复时的 Redis 最新状态和 MySQL 历史。测试会清理自己的 Redis 字段、历史与临时配置，MySQL 自增序号会前移。

## 点位分钟统计

[PointHistoryStore.summarizeByMinute](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/telemetry/PointHistoryStore.java) 按点位查询已入库的原始样本，返回按北京时间自然分钟升序排列的[最小值、最大值、平均值和有效样本数](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/telemetry/PointMinuteStats.java)。按需计算，无需新增表或启动定时汇总任务。迟到样本入库后，再查询原窗口即可复算。

| 周期 | 由谁决定 | 示例 |
| --- | --- | --- |
| 设备采集 | MySQL 任务的 `interval_ms` | 任务 10 每秒采一次 |
| 历史汇总 | 本次查询按北京时间整分划分，每个窗口 60 秒 | 08:00:00.000 至 08:01:00.000，右端不含 |
| 页面刷新 | WebSocket 每秒推送完整快照 | 仅查询已订阅页面，不触发设备重读 |

统计先取毫秒区间 `[from, to)`，再按 `collected_at` 分钟分组。首尾不足一分钟时只算范围内的样本。仅统计 `GOOD` 数值，每条等权，布尔值和失败样本均不参与。没有有效数值的分钟不返回，实际读数为零时正常计数。相同毫秒的不同样本 ID 分别计数，重发同一 ID 只计一次。

[MySQL 查询](backend/iot-server/src/main/resources/mapper/IotPointHistoryMapper.xml)按采集时间升序逐行读取时间和两个数值字段。[分钟累加器](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/service/MinuteAccumulator.java)用 `BigDecimal` 精确求和。平均值能除尽时保留全部精度，循环小数按 `DECIMAL128` 保留 34 位有效数字，使用 `HALF_EVEN` 舍入。

### 已知读数复算

[MinuteStatisticsIT](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/MinuteStatisticsIT.java) 在同一个 MySQL 事务内写入测试样本，核对原始明细、Java 统计与独立 SQL 聚合，结束后回滚。准备好历史表即可运行，无需 Redis 或模拟器。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=MinuteAccumulatorTest,MinuteStatisticsIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

| 分钟（北京时间） | 有效电压（V，按采集时间） | 最小值 | 最大值 | 平均值 | 有效条数 |
| --- | --- | ---: | ---: | ---: | ---: |
| 08:00，迟到前 | 220、222、224、226 | 220 | 226 | 223 | 4 |
| 08:00，补入 08:00:30 并重发首条后 | 220、222、218、224、226 | 218 | 226 | 222 | 5 |
| 08:01 | 230 | 230 | 230 | 230 | 1 |

08:00:20 的超时样本保留在明细中。补入后两分钟共有 7 条原始记录，其中 6 条有效，第一分钟的平均电压为 `(220 + 222 + 218 + 224 + 226) / 5 = 222 V`。

对示例电压点 101，可修改下面的时间范围（北京时间）核对实际读数。`text_count` 为 0 时，SQL 的定点数统计覆盖全部有效数值。若该列大于 0，需用 Java 统计合并 `numeric_text` 中的极端读数。

```sql
SELECT DATE_FORMAT(collected_at, '%Y-%m-%d %H:%i:00') AS minute_start,
       MIN(numeric_value) AS min_value, MAX(numeric_value) AS max_value,
       AVG(numeric_value) AS avg_value, COUNT(numeric_value) AS decimal_count,
       COUNT(numeric_text) AS text_count
FROM iot_point_history
WHERE point_id = 101 AND quality = 'GOOD'
  AND collected_at >= '2026-12-22 08:00:00.000'
  AND collected_at <  '2026-12-22 08:02:00.000'
  AND (numeric_value IS NOT NULL OR numeric_text IS NOT NULL)
GROUP BY minute_start
ORDER BY minute_start;
```

## 实时与历史查询接口

[TelemetryController](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/controller/TelemetryController.java) 提供两个只读接口，查询不会触发设备通信。启动服务后可直接调用，也可将 [week04-openapi.yaml](docs/week04-openapi.yaml) 导入 Apifox。该文件只包含本周新增的两个接口，已有的设备、点位和任务接口仍使用 [week02-openapi.yaml](docs/week02-openapi.yaml)。

```powershell
$base = 'http://127.0.0.1:8080/api'
Invoke-RestMethod "$base/devices/1/latest" | ConvertTo-Json -Depth 4

# 查询电压点位最近一小时，翻页时保持 from 和 to 不变。
$end = [DateTimeOffset]::UtcNow.ToOffset([TimeSpan]::FromHours(8))
$from = $end.AddHours(-1).ToString("yyyy-MM-dd HH:mm:ss.fff")
$to = $end.ToString("yyyy-MM-dd HH:mm:ss.fff")
Invoke-RestMethod "$base/points/101/history?from=$from&to=$to&page=1&size=100" | ConvertTo-Json -Depth 5
```

### GET /api/devices/{id}/latest

按点位 ID 升序返回设备当前配置的所有点位。设备没有点位时返回空数组。尚无样本的点位保留 `pointId`、`pointCode`、`pointName`、`unit`，读数、时间和质量等字段为空。

| 响应字段 | 含义 |
| --- | --- |
| `value`、`collectedAt` | 最后有效值及其北京时间，从未成功时均为空 |
| `quality` | 供页面展示的 GOOD、BAD 或 STALE，规则见[新鲜度判断](#redis-最新值与新鲜度) |
| `lastQuality`、`lastAttemptAt` | 最近一次尝试的实际质量和北京时间 |
| `failureType`、`failureReason` | 最近一次失败的类别和原因，成功后清空 |

例如 `quality=STALE`、`lastQuality=BAD` 且 `value=220.5` 表示最近尝试失败，保留的 220.5 V 已经过期。最新值查询无法取得 MySQL 连接或读取 Redis 失败时返回 503，避免将存储故障显示成没有样本。

### GET /api/points/{id}/history

| 查询参数 | 约定 |
| --- | --- |
| `from`、`to` | 必填，范围为 `[from, to)`，开始早于结束。格式为 `yyyy-MM-dd HH:mm:ss.SSS`，北京时间年份 1000 至 9999 |
| `page` | 从 1 开始，默认 1 |
| `size` | 每页 1 至 1000 条，默认 100 |

直接拼接 URL 时将空格编码成 `%20`，例如 `2026-12-22%2016:00:00.000`。

返回 `page`、`size`、`total` 和 `records`。按采集时间、历史主键降序排列，失败记录计入总数，失败行的 `value` 为空。没有匹配记录或超出末页时 `records` 为空数组。总数与明细来自单次请求内的同一数据库快照。跨请求翻页期间若有迟到样本写入，后续页的位置仍可能变化。

两个接口的 ID 必须为正整数。参数错误返回 400，当前设备或点位不存在时返回 404，点位缺少所属设备时历史查询返回 409。错误响应统一包含 `status` 和 `message`。

### 查询接口测试

第一条命令无需数据库。第二条使用真实 MySQL 和 Redis，并通过 Spring MVC 的 MockMvc 验证响应。需要[当前表结构](#mysql-建表与升级)和可用的 Redis 开发实例，测试关闭自动调度，无需另外启动服务或模拟器。MySQL 测试事务回滚，自增序号会前移，Redis 只清理本次测试写入的字段。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=TelemetryControllerTest,TelemetryQueryServiceTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=TelemetryApiIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

## 第 4 周数据流验收

[第 4 周验收报告](docs/week04-report.md)记录了跨年窗口逐页对账、分钟统计及模拟电表断线恢复结果。[Week04AcceptanceIT](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/Week04AcceptanceIT.java) 在本机随机端口启动 HTTP 服务和 FC03 模拟电表，使用真实 MySQL、Redis 和异步历史线程。无需另启应用或 Python 模拟器。

1. 使用隔离开发库，确认已完成 [MySQL 建表与升级](#mysql-建表与升级)。已有示例数据时不要重复插入。完整回归中的 `IotDatabaseIT` 还会核对第 2 周示例。
2. 为 Maven 进程设置好 [Redis 连接参数](#redis-最新值与新鲜度)。测试只调度新建任务，提交后按本次设备和点位 ID 清理 MySQL 记录和 Redis 字段。自增序号会前移，强制中断可能留下 `W4_` 开头的临时设备及关联数据。
3. 在仓库根目录运行以下命令。单独复现 4.6 时只需第一条。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=Week04AcceptanceIT" "-Dsurefire.failIfNoSpecifiedTests=false" test

# 第 4 周集成测试和后端全模块常规构建
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=IotDatabaseIT,PointHistoryIT,CollectionHistoryIT,RedisLatestValueIT,CollectionLatestIT,MinuteStatisticsIT,TelemetryApiIT,Week04AcceptanceIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -f backend/pom.xml -B -ntp verify
```

在 `backend/iot-server/target/surefire-reports/TEST-com.maxqiu.iotlab.server.service.Week04AcceptanceIT.xml` 查找“第四周验收”。固定窗口内共 7 条，逐页为 2、2、2、1、0 条。电表阶段应依次观察到 GOOD、BAD、STALE、GOOD，最后确认本次数据已清理。

## 第 3 周五台电表验收

[十分钟运行报告](docs/week03-report.md)包含每个任务的周期偏差、执行耗时、排队深度和故障恢复过程。该测试替换了历史与最新值存储实现，保留原有日志统计，不写历史和 Redis。复现时需完成[设备表升级](#mysql-建表与升级)，无需另外启动应用或 Python 模拟器。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=Week03RunIT" "-Dweek03.run=true" "-Dsurefire.failIfNoSpecifiedTests=false" test
python .\simulator\week03_report.py
```

[Week03RunIT](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/Week03RunIT.java) 启动 5 个只监听本机临时端口的 [FC03 模拟电表](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/TestMeter.java)。测试只调度本次新建的任务，提交并清理 5 台设备、6 个任务和 10 个点位。自增序号会前移。等待 Maven 正常结束，强制终止进程可能会留下编码以 `W3_` 开头的测试设备。

测试会预热约 5 秒，再运行 600 秒。日志追加到 `backend/iot-server/target/week03-run.log`。[统计脚本](simulator/week03_report.py)使用 Python 标准库，读取最近一次运行，校验原始请求、样本值、同设备会话重叠和改频结果，在 `backend/iot-server/target/week03/` 下输出逐次记录、汇总、事件 CSV 和时间线图。重新运行不会覆盖文档中的验收数据。

查看 DEBUG 日志时可按以下字段定位同一轮采集。计划时刻和实际时刻均为 Unix 毫秒，重试序号 0 表示正常周期。

| 日志前缀 | 后续字段顺序 |
| --- | --- |
| 采集触发 | 设备 ID、任务 ID、周期毫秒、计划时刻、重试序号、触发时刻、工作池等待队列深度、处理方式 |
| 采集执行 | 设备 ID、任务 ID、周期毫秒、计划时刻、重试序号、实际开始时刻、执行耗时微秒、执行结果 |
| 会话占用 | 设备 ID、操作模式、获得锁后的纳秒读数、释放锁前的纳秒读数。仅供同一 JVM 内比较先后与耗时 |

## 数据库集成测试

[IotDatabaseIT](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/IotDatabaseIT.java) 通过 MyBatis-Plus 只读查询 MySQL。运行前确认 `iot-server` 的数据源指向 `iot_lab`，并已[导入示例数据和升级设备表](#mysql-建表与升级)。已有示例数据时无需重复插入。

在 IDEA 中直接运行测试类，或在仓库根目录执行以下命令。测试会加载 Spring 容器，无需另外启动 Web 服务或模拟电表。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=IotDatabaseIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```

确认输出包含 `IotDatabaseIT` 和 3 个通过的用例。测试分别核对设备 `METER_01` 的连接参数、任务 10 的采集策略，以及电压和电流的地址、比例与单位。如果修改过这些示例配置，断言会指出差异。

## 构建与常规测试

以下命令无需启动模拟器或 MySQL。常规构建跳过依赖外部环境的 `*IT` 测试。[ModbusReaderTest](backend/iot-protocol/src/test/java/com/maxqiu/iotlab/protocol/ModbusReaderTest.java) 在本机临时端口验证 FC01 至 FC04 的请求和响应。

```powershell
# 构建所有模块、运行常规测试并打包
mvn -f backend/pom.xml -B -ntp verify

# 仅运行单点解码测试
mvn -f backend/pom.xml -B -ntp -pl iot-protocol "-Dtest=RegisterDecoderTest" test

# 仅运行第 1 周的 FC03 负面测试
mvn -f backend/pom.xml -B -pl week01-modbus-demo "-Dtest=ModbusTcpDemoTest" test
```

## 使用 Apifox 手动采集

1. 确认已完成 [MySQL 建表与升级](#mysql-建表与升级)。数据源指向 `iot_lab` 库，使用其他开发库时可设置 `SPRING_DATASOURCE_URL`、`SPRING_DATASOURCE_USERNAME` 和 `SPRING_DATASOURCE_PASSWORD`。模拟器和 Java 服务运行在同一台机器上。
2. 按[开发库说明](#mysql-建表与升级)启动五表模拟器。项目未设置 `server.address`，除模拟写入外的接口尚未接入鉴权，本机联调时请将监听地址限定为 `127.0.0.1`。在 IDEA 的 `IotServerApplication` 运行配置中，将 `--server.address=127.0.0.1` 填入程序参数（Program arguments）后启动，或完成 Maven 打包后执行下面的命令。
3. 通过下面的 IDEA 插件步骤上传接口，或在 Apifox 中导入 [week02-openapi.yaml](docs/week02-openapi.yaml)。同一批接口选一种方式即可。将环境的前置 URL 设为 `http://127.0.0.1:8080`，路径已包含 `/api`。如果调整了服务端口，同步修改前置 URL。

```powershell
java -jar .\backend\iot-server\target\iot-server-0.0.1-SNAPSHOT.jar --server.address=127.0.0.1
```

### 从 IDEA 上传到 Apifox

后端工程根目录的 [.apifox-helper.properties](backend/.apifox-helper.properties) 配置解析规则。上传前在 Apifox Helper 中确认目标项目、模块和覆盖方式，已有接口时先检查是否会覆盖手工维护的示例。访问令牌只保存在本机插件设置中。

选择 [controller 包](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/controller) 中的三个 `Iot*Controller` 和 `TelemetryController`，用 Apifox Helper 预览接口。方法 Javadoc 首行为接口名，`@folder` 指定目录。共 19 个接口，分别位于 `设备管理/设备`（6 个）、`设备管理/点位`（6 个）、`采集管理/采集任务`（5 个）、`数据管理/实时数据`（1 个）和 `数据管理/历史数据`（1 个）。

上传前检查 `POST /api/collect-tasks/{id}/execute` 的成功响应为数组，`value` 可以是数字或布尔值。若插件预览未完整展示 Java record 字段、条件必填说明、201/204 状态码或错误响应，可使用上面的 OpenAPI 文件导入。

### 先用已有配置验证通信

| 顺序 | 请求 | 预期结果 |
| --- | --- | --- |
| 1 | `GET /api/devices/1` | 设备编码 `METER_01`，端口 15501，Unit ID 为 1 |
| 2 | `GET /api/devices/1/points` | 点位 101 和 102，地址分别为 0 和 1 |
| 3 | `POST /api/devices/1/test-connection` | `connected` 为 true，只验证 TCP 握手 |
| 4 | `POST /api/points/101/read` | 读取当前电压，工程值随模拟器变化 |
| 5 | `POST /api/collect-tasks/10/execute` | 一轮返回电压和电流，数值随模拟器变化 |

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
- [MeterReadService](backend/iot-server/src/main/java/com/maxqiu/iotlab/server/service/MeterReadService.java) 每次手动执行任务时重新查询设备和任务，只选择同时匹配设备 ID、任务 ID 且已启用的点位。先校验全部点位配置，再按任务的 `timeoutMs` 复用或建立连接，在同一连接上逐块读取，遇到失败结束本轮。
- FC01、FC02 读取 BOOL，字节顺序、比例和偏移量都留空。FC03、FC04 读取数值，这三项都要填写。单寄存器用 ABCD，双寄存器按手册配置。详见[设备、点位与采集任务](docs/设备、点位与采集任务.md)。
- 400 表示请求或解码配置有误，404 表示记录不存在，409 表示编码重复、关联冲突、设备或任务停用、任务无可采集点位。502 表示通信、设备响应或解码失败，504 表示超时。地址 2 超出模拟电表范围，试读应返回 502 和设备异常码 `0x02`。

### 运行接口集成测试

[IotApiIT](backend/iot-server/src/test/java/com/maxqiu/iotlab/server/IotApiIT.java) 通过 Spring MVC 调用实际 Service、MySQL 和模拟电表。请使用已导入示例数据的开发库并启动模拟器，无需另启 Web 服务。测试会创建临时记录并回滚，MySQL 自增序号可能前移。

```powershell
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=IotDatabaseIT,IotApiIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
```
