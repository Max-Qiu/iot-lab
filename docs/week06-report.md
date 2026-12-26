# 第 6 周验收｜告警与受控写入

> 本文保留当时的 UTC 验收记录。当前开发环境使用[北京时间](../README.md#北京时间约定)。

2026-12-24 验收通过。**9 个被拒绝的命令均未进入写入入口，12 个并发升温请求只下发一次 FC06。** 实测温度连续 3 次超过 80 ℃，只产生 1 条告警。人工确认后，实测温度降到 78 ℃ 时告警仍在，达到 75 ℃ 时恢复。触发与恢复的读数、时间均与 MySQL 历史样本相符。

[联调日志](week06/acceptance.log) · [模拟器日志](week06/simulator.log) · [MySQL 查询结果](week06/mysql.tsv) · [对账 SQL](../sql/acceptance/week06-acceptance.sql) · [自动验收测试](../backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/Week06AcceptanceIT.java)

## 1. 怎么证明拒绝发生在写入之前

测试通过 `127.0.0.1:52417` 上的 Spring Boot 服务向 `POST /api/devices/{id}/commands` 发送真实 HTTP 请求。测试启动时关闭自动采集，先跑完所有拒绝用例。用 Mockito Spy 记录 [TemperatureSetpointWriter](../backend/iot-server/src/main/java/com/maxqiu/iotlab/server/service/TemperatureSetpointWriter.java) 的调用次数，保留真实写入实现。拒绝阶段结束时调用次数为 0。随后仅为设备 66001 调度每秒一次的采集任务。

| 场景 | 请求或配置 | HTTP | 新增拒绝审计 |
| --- | --- | --- | ---: |
| 未认证 | 无令牌、错误令牌 | 401 | 2 |
| 未授权 | 有效令牌，写权限关闭 | 403 | 1 |
| 白名单外 | 设备 66002、实测点 660011 | 422 | 2 |
| 白名单点位不可写 | 设定点 660012 的 `writable` 从 1 改为 0 | 422 | 1 |
| 越界 | 9.9 ℃、90.1 ℃ | 422 | 2 |
| 步长不符 | 25.01 ℃ | 422 | 1 |

恢复 `writable=1` 后，用原请求标识再次提交，仍返回 422。因此这一阶段共 10 次 HTTP 请求，对应 9 个标识、9 条 `REJECTED` 记录。未认证的两条记录发起人为空，其他记录均为 `week06-operator`。每条记录都有目标值、请求时间、拒绝原因和完成时间。

## 2. 并发重试与物理写入次数

本次请求标识共用前缀 `64ec377f-144c-4aae-88c3-a2238a319601-`。12 个并发请求使用同一个 `heat` 标识，将设定值改为 85.5 ℃。其中 1 个返回 200，11 个在命令执行中返回 202。用 85.50 ℃ 重试得到原成功回执，更换为 86 ℃ 返回 409，无令牌重试返回 401。回到 25 ℃ 后再次提交同一升温命令，仍返回原结果，设备没有重新升温。

| 请求后缀 | 模拟器收到 FC06 的时间（UTC） | FC03 读回 | 写入用途 |
| --- | --- | ---: | --- |
| `heat` | 09:18:17.806 | 85.5 ℃ | 持续超限 |
| `hold` | 09:18:25.740 | 78.0 ℃ | 验证滞回 |
| `boundary` | 09:18:26.673 | 75.0 ℃ | 验证恢复边界 |
| `reset` | 09:18:27.931 | 25.0 ℃ | 恢复初始设定 |

写入入口共调用 4 次，模拟器记录 4 次 FC06，审计表有 4 条 `SUCCESS`。加上上节的 9 条拒绝记录，共 13 条审计。并发时 200 和 202 的数量可能随调度变化，验收要求同一标识只执行一次、最终结果可查。

## 3. 告警状态与历史数据

规则 66001 监测实测点 660011。实测温度严格大于 80 ℃ 时触发，低于或等于 75 ℃ 时恢复。确认只记录人员与时间，不改变告警状态。以下为同一事件（ID 1）的观测记录，时间均为 UTC。

| 时间 | 实测温度或操作 | 事件结果 |
| --- | --- | --- |
| 09:18:17.631 | 25.0 ℃ | 无活动告警 |
| 09:18:23.569 | 82.6 ℃ | 首次越界，触发 `ACTIVE` |
| 09:18:24.562 | 85.5 ℃ | 仍为原事件，未确认 |
| 09:18:24.809 | 验收员确认 | 连续两次确认均返回 204，仍为 `ACTIVE` |
| 09:18:25.573 | 85.5 ℃ | 连续第三个超限样本，未新增事件 |
| 09:18:26.574 | 78.0 ℃ | 处于滞回区，仍为已确认的活动事件 |
| 09:18:27.570 | 75.0 ℃ | 变为 `RECOVERED`，保留首次确认人和时间 |
| 09:18:33.564 | 25.0 ℃ | 两个点位均回到初始值，活动事件数为 0 |

共采集 17 轮、34 条 `GOOD` 样本。对账 SQL 按点位和采集时间分别关联触发与恢复样本，`trigger_matches` 和 `recovery_matches` 均为 1。完整序列见 [MySQL 查询结果](week06/mysql.tsv)。联调日志行首使用 UTC+8，响应内的业务时间、模拟器和查询结果均为 UTC。

## 4. 复现与回归

环境为 JDK 25、Spring Boot 4.1.3、MySQL 8.4.2 独立演示库 `iot_lab_week06`、Redis 空闲的 15 号库及 `127.0.0.1:15601` 上的 PyModbus 温控器。按 [README 6.6](../README.md#66-告警与写入联调验收) 启动独立模拟器并运行 `Week06AcceptanceIT`，本次 1 项通过，未跳过。测试会生成临时令牌，仅在本机测试实例内启用写权限。完成后运行 [对账 SQL](../sql/acceptance/week06-acceptance.sql)，将查询结果与模拟器日志逐项比较。

另从仓库根目录运行以下回归。第 2 条使用上述演示库环境变量。

```powershell
mvn -f backend/pom.xml -B -ntp verify
mvn -f backend/pom.xml -B -ntp -pl iot-server -am "-Dtest=AlarmCommandModelIT,AlarmEvaluationIT,AlarmRestartIT,AlarmApiIT,DeviceCommandApiIT" "-Dsurefire.failIfNoSpecifiedTests=false" test
& .\simulator\.venv\Scripts\python.exe simulator/test_week06_temperature.py -v
Set-Location frontend
corepack pnpm test
```

- 常规构建 270 项、MySQL 专项回归 25 项、模拟器 2 项、前端 20 项均通过。专项回归包含连续 100 次超限去重、重启后恢复、并发确认和命令失败后不重发。
- 首次在复制的演示库运行时，3 项模型测试因 `CREATE TABLE LIKE` 重命名了 `CHECK` 约束而失败。数据库已拒绝违规写入。[模型测试](../backend/iot-server/src/test/java/com/maxqiu/iotlab/server/service/AlarmCommandModelIT.java)改为核对底层 MySQL 错误码 3819。修正后在演示库和原开发库分别验证 6 项均通过，未修改业务约束。
- 本次覆盖本机单实例、单操作者和固定白名单模拟器。告警查询与确认通过 HTTP 验证，页面使用前端自动化测试。写权限默认关闭，未向实际设备发包。
