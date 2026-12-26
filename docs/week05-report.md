# 第 5 周验收｜五台电表实时监控

> 本文保留当时的 UTC 验收记录。当前开发环境使用[北京时间](../README.md#北京时间约定)。

2026-12-23 验收通过。五台本机 Modbus TCP 模拟电表共十个点位，均在浏览器和 WebSocket 验收客户端中接入同一套服务。单独断开 3 号电表后，其余四台在 100 秒对账窗口内各采到 100 组有效读数。管理端能区分电表离线、读数过期和浏览器断线。

本次使用生产构建的管理端、Spring Boot、独立 MySQL 8.4.2 演示库 `iot_lab_week05` 和开发 Redis 的空闲 15 号库。每台电表每秒一次 FC03 批量读取，超时 500 ms，额外重试 0 次。下文时间均为 UTC，截图中的“上次刷新”和 [Tomcat 访问日志](week05/http.log)使用本地时间 UTC+8。

## 1. 五台电表同时更新

验收客户端同时订阅总览和五条单设备连接。下表为连续五帧中首尾读数，完整序列见[接口联调记录](week05/acceptance.log)。十个点位均有变化。

| 电表 | 电压首值 → 末值 (V) | 电流首值 → 末值 (A) | 3 号故障期间收到的正常采集时间数 |
| --- | --- | --- | --- |
| 1 | 217.4 → 216.7 | 3.49 → 3.28 | 19 |
| 2 | 217.6 → 219.2 | 4.12 → 3.91 | 19 |
| 3 | 220.6 → 221.1 | 4.79 → 4.72 | 故障注入对象 |
| 4 | 222.0 → 222.8 | 5.68 → 5.79 | 19 |
| 5 | 223.5 → 222.1 | 6.83 → 7.05 | 19 |

![五台设备同时在线，失败次数为零](week05/overview.jpg)

浏览器打开 [3 号电表详情截图](week05/detail.jpg) 对应的页面。14:04:05.358 的读数为 218.1 V、4.85 A，保持页面不操作，14:04:09.356 更新为 218.7 V、5.05 A。

## 2. 单台电表掉线与恢复

| 时间 | 观测结果 |
| --- | --- |
| 14:05:33.360 | 3 号最后一次有效采集为 221.1 V、4.72 A |
| 14:05:33.717 | 模拟器关闭 3 号监听端口，其他四台继续运行 |
| 14:05:34.363 | 首次失败。设备显示 OFFLINE，点位显示 BAD，保留值与有效时间不变 |
| 14:05:38.534 | 收到 STALE 快照，最近一次尝试仍为 BAD，页面列出失败原因 |
| 14:05:54.351 | 第六次通信失败 |
| 14:05:54.713 | 模拟器恢复监听，采集端仍在退避等待 |
| 14:06:10.363 | 下一次读取成功，设备回到 ONLINE，两个点位恢复 GOOD，221 V、5.07 A，连续失败归零且错误清空 |

模拟器恢复监听与首次重新采到有效数据之间相隔约 15.65 秒。设备状态以实际通信结果为准。详见[模拟器记录](week05/simulator.log)和[恢复截图](week05/recovery.jpg)。

![浏览器仍在实时更新，电表离线并显示上次有效值和过期标记](week05/offline.jpg)

## 3. 历史曲线与 MySQL 对账

在点位 550031 查询 `[2026-12-23T14:04:40Z, 2026-12-23T14:06:20Z)`。本次验收记录了 64 条有效样本和 6 条失败样本。图中的红色菱形表示采集失败。下方截图保留旧版页面的黄色标记，当前版本只标记实际失败记录，不再按采集周期推算漏采。

![3 号电表电压历史，包含故障空档和恢复后的曲线](week05/history.jpg)

[MySQL 汇总及故障明细](week05/mysql.tsv)与曲线一致。3 号电表两个点位各 70 条，其他八个点位各 100 条。共 940 条，样本 ID 全部唯一，928 条有效，12 条失败且数值为空。验收脚本另用故障前后约 42 秒的窗口核对历史接口和 WebSocket 恢复值，每个点位各 12 条，其中 6 条失败。两个统计窗口不同。

```sql
SELECT device_id, point_id, COUNT(*) AS samples, COUNT(DISTINCT sample_id) AS distinct_ids,
       SUM(quality = 'GOOD') AS good, SUM(quality = 'BAD') AS bad,
       SUM(quality = 'BAD' AND numeric_value IS NULL) AS bad_null,
       COUNT(DISTINCT numeric_value) AS distinct_values
FROM iot_point_history
WHERE collected_at >= '2026-12-23 14:04:40' AND collected_at < '2026-12-23 14:06:20'
GROUP BY device_id, point_id
ORDER BY device_id, point_id;
```

## 4. 浏览器断线、重连和刷新

保持详情页打开，停止验收用后端。浏览器立即提示数据可能失效，两行质量均显示“实时性未知”。后端重启后，浏览器于 14:07:20 自动完成握手，先收到 STALE 快照，在 14:07:24.453 已显示新的 GOOD 读数 220.9 V、5.41 A。整个过程无需手动刷新。

![实时通道中断后，保留值的实时性未知](week05/disconnect.jpg)

连续重载详情页两次并点击一次“刷新”。[刷新窗口日志](week05/refresh.log)中有 9 次 REST GET 和 2 次 WebSocket 握手。对应的模拟器累计 FC03 请求从每台 65 次增至 70 次，其他功能码为 0。全程 38 个请求均为 GET，其中 26 个 HTTP 200、12 个协议升级 101。日志中未带查询参数的路径末尾 `-` 是 Tomcat 的空查询串占位符。没有写入或手动采集请求。

## 5. 复现演示

以下步骤从仓库根目录执行。需已按 [README](../README.md) 安装模拟器和管理端依赖，并具备已升级至第 5 周的 MySQL 表结构。演示使用固定编号，选独立的空库和空闲的 Redis 逻辑库，避免与日常采集共用数据。

1. 在 MySQL 新建演示库。可从已升级的 `iot_lab` 只复制表结构，再执行一次 [week05-demo.sql](../sql/demo/week05-demo.sql)。

```sql
CREATE DATABASE iot_lab_week05 CHARACTER SET utf8mb4;
CREATE TABLE iot_lab_week05.iot_device LIKE iot_lab.iot_device;
CREATE TABLE iot_lab_week05.iot_collect_task LIKE iot_lab.iot_collect_task;
CREATE TABLE iot_lab_week05.iot_point LIKE iot_lab.iot_point;
CREATE TABLE iot_lab_week05.iot_point_history LIKE iot_lab.iot_point_history;

-- 用 6.2 及之后的代码复现时，还需从已升级的开发库复制告警表结构，保留空规则集。
CREATE TABLE iot_lab_week05.iot_alarm_rule LIKE iot_lab.iot_alarm_rule;
CREATE TABLE iot_lab_week05.iot_alarm_event LIKE iot_lab.iot_alarm_event;
```

2. 终端一启动[五台电表模拟器](../simulator/week05_demo.py)，仅监听本机 15501 至 15505，Unit ID 均为 1。

```powershell
& .\simulator\.venv\Scripts\python.exe simulator/week05_demo.py
```

3. 终端二启动服务。下例使用项目默认的 MySQL 主机和端口，独立实例需替换连接地址并提供相应账号。确认 Redis 15 号库可用于演示。

```powershell
mvn.cmd -f backend/pom.xml -q verify
$env:SPRING_DATASOURCE_URL = 'jdbc:mysql://mysql:3306/iot_lab_week05?useSSL=false&allowPublicKeyRetrieval=true&connectionTimeZone=%2B08:00&forceConnectionTimeZoneToSession=true'
$env:SPRING_DATA_REDIS_DATABASE = '15'
java.exe -jar backend/iot-server/target/iot-server-0.0.1-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=38085
```

4. 终端三构建并预览管理端，打开[设备总览](http://127.0.0.1:35176/devices)，进入[3 号电表详情](http://127.0.0.1:35176/devices/55003)。

```powershell
Set-Location frontend
$env:VITE_API_TARGET = 'http://127.0.0.1:38085'
corepack pnpm build
corepack pnpm preview --port 35176 --strictPort
```

5. 终端四用 Node.js 24 运行[验收脚本](../simulator/week05_acceptance.mjs)。脚本在收到五台电表的变化读数后创建 `backend/iot-server/target/meter3.offline`，观察故障后移除标记，等待退避结束并核对历史接口。正常结束输出“五台电表验收通过”。如强制中断时标记仍在，移除该标记可恢复 3 号监听。

```powershell
node.exe simulator/week05_acceptance.mjs http://127.0.0.1:35176
```

6. 在历史页按接口返回的采集时间选择区间。保持详情页打开，停止并重新启动终端二的服务，确认断线提醒和自动恢复。完成后停止模拟器、前端和后端。若复用 Redis，清理前先确认演示数据归属，仅处理设备 55001 至 55005 的演示字段。

本次回归通过 184 个后端测试和 18 个前端测试，前端类型检查、格式检查、ESLint 和生产构建均通过。验收结束后已停止临时进程，仅清理本次写入的 10 个 Redis 字段，15 号库恢复为空。
