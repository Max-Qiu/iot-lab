"""第 7 周存储故障实测。只启动专用后端，不停共享服务、不改业务表结构。"""

import argparse
import asyncio
import csv
import json
import os
import re
from collections import Counter
from contextlib import AsyncExitStack, asynccontextmanager, closing, contextmanager
from datetime import datetime
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import urlopen

from week07_report import MARKER, analyze, local_time


ROOT = Path(__file__).resolve().parents[1]
SERVER = ROOT / "backend/iot-server"
OUTPUT = SERVER / "target/week07-storage"
LOG = OUTPUT / "backend.log"
HOST = "127.0.0.1"
DATABASE = "iot_lab_week07"
REDIS_DB = 14
DEVICES = range(77001, 77021)
POINTS = {device * 100 + seq for device in DEVICES for seq in range(1, 21)}
SAMPLE = re.compile(r"PointSample\[sampleId=([0-9a-f-]{36}), deviceId=(\d+), pointId=(\d+),")


class StorageLink:
    """在本机随机端口转发专用后端的连接。中断时同时关闭长连接、拒绝新连接。"""

    def __init__(self, host, port):
        self.host = host
        self.port = port
        self.blocked = False
        self.clients = set()

    def disconnect(self):
        self.blocked = True
        for client in self.clients:
            client.close()

    async def handle(self, reader, writer):
        self.clients.add(writer)
        upstream = None
        try:
            if self.blocked:
                return
            source, upstream = await asyncio.open_connection(self.host, self.port)
            if self.blocked or writer.is_closing():
                return
            await asyncio.gather(self.pipe(reader, upstream), self.pipe(source, writer))
        except OSError:
            # 注入中断时已在途的连接也会被关闭。
            pass
        finally:
            self.clients.discard(writer)
            writer.close()
            if upstream:
                upstream.close()

    @staticmethod
    async def pipe(reader, writer):
        try:
            while data := await reader.read(65536):
                writer.write(data)
                await writer.drain()
        finally:
            writer.close()

    async def listen(self, stack):
        server = await asyncio.start_server(self.handle, HOST, 0)
        await stack.enter_async_context(server)
        stack.callback(self.disconnect)
        return server.sockets[0].getsockname()[1]


def check_config(cursor):
    cursor.execute("SELECT DATABASE()")
    if cursor.fetchone()[0] != DATABASE:
        raise RuntimeError("仅允许使用第 7 周演示库")
    cursor.execute("SELECT id, host, port, unit_id FROM iot_device WHERE enabled=1 ORDER BY id")
    if list(cursor) != [(d, HOST, 15700 + d - 77000, 1) for d in DEVICES]:
        raise RuntimeError("请先核对 7.1 的 20 台回环电表")
    cursor.execute("SELECT id, device_id, interval_ms, timeout_ms, retry_count FROM iot_collect_task "
                   "WHERE enabled=1 ORDER BY id")
    if list(cursor) != [(d, d, 5000, 1000, 0) for d in DEVICES]:
        raise RuntimeError("请使用 7.1 默认的采集任务")
    cursor.execute("SELECT id FROM iot_point WHERE enabled=1 AND device_id=collect_task_id AND writable=0")
    if {row[0] for row in cursor} != POINTS:
        raise RuntimeError("请使用 7.1 默认的 400 个只读点位")


def latest(cache):
    with cache.pipeline(transaction=False) as pipeline:
        for device in DEVICES:
            pipeline.hgetall(f"iot:device:{device}:latest")
        return {int(field): int(json.loads(value)["lastAttemptAtMs"])
                for values in pipeline.execute() for field, value in values.items() if int(field) in POINTS}


def latest_status():
    try:
        with urlopen(f"http://{HOST}:18707/api/devices/77001/latest", timeout=3) as response:
            if len(json.load(response)) != 20:
                raise RuntimeError("最新值接口未返回 20 个点位")
            return response.status
    except HTTPError as error:
        error.close()
        return error.code


@asynccontextmanager
async def backend(mysql, cache, no_retry):
    async with AsyncExitStack() as stack:
        mysql_port = await mysql.listen(stack)
        redis_port = await cache.listen(stack)
        # 限制专用进程的取连接等待和表锁等待，正常的 5 秒周期可容纳一次故障轮次。
        url = (f"jdbc:mysql://{HOST}:{mysql_port}/{DATABASE}?useSSL=false&connectionTimeZone=%2B08:00"
               "&forceConnectionTimeZoneToSession=true&allowPublicKeyRetrieval=true"
               "&sessionVariables=lock_wait_timeout=1,innodb_lock_wait_timeout=1")
        args = ["java", "-jar", str(SERVER / "target/iot-server-0.0.1-SNAPSHOT.jar"),
                f"--server.address={HOST}", "--server.port=18707", "--iot.collection.enabled=true",
                "--iot.control.writable=false", f"--spring.datasource.url={url}",
                "--spring.datasource.hikari.connection-timeout=700",
                f"--spring.data.redis.host={HOST}", f"--spring.data.redis.port={redis_port}",
                f"--spring.data.redis.database={REDIS_DB}", "--logging.level.iot.metrics=DEBUG",
                "--logging.level.com.maxqiu.iotlab.server.telemetry.TelemetryService=DEBUG",
                "--spring.output.ansi.enabled=never", "--logging.charset.console=UTF-8"]
        if no_retry:
            args.append("--iot.history.retry-count=0")
        with LOG.open("wb") as log:
            process = await asyncio.create_subprocess_exec(*args, stdout=log, stderr=asyncio.subprocess.STDOUT)
            try:
                for _ in range(300):
                    if process.returncode is not None:
                        break
                    if MARKER + "WORKERS," in LOG.read_text(encoding="utf-8", errors="replace"):
                        yield
                        return
                    await asyncio.sleep(0.1)
                raise RuntimeError(f"专用后端未开始采集，请核对模拟器、端口及 {LOG}")
            finally:
                if process.returncode is None:
                    process.terminate()
                await process.wait()


def history_ids(cursor, watermark):
    cursor.execute("SELECT sample_id FROM iot_point_history WHERE id > %s", (watermark,))
    return {row[0] for row in cursor}


def storage_ready(name, cursor, cache, before, start, watermark, backlog):
    if name == "history_recovered" and backlog:
        return backlog <= history_ids(cursor, watermark)
    if name == "redis_recovered":
        current = latest(cache)
        return all(current.get(p, 0) > before.get(p, 0) for p in POINTS)
    cursor.execute("SELECT COUNT(DISTINCT point_id) FROM iot_point_history "
                   "WHERE id > %s AND collected_at >= %s AND quality='GOOD'", (watermark, start))
    return cursor.fetchone()[0] == len(POINTS)


async def exercise(cursor, cache, watermark, no_retry):
    mysql = StorageLink("mysql", 3306)
    redis_link = StorageLink("redis", 6379)
    phases = []
    before = latest(cache)
    start = datetime.now()
    backlog = set()
    async with backend(mysql, redis_link, no_retry):
        loop = asyncio.get_running_loop()
        deadline = loop.time()
        for name in ("baseline", "redis", "redis_recovered", "history", "history_recovered", "mysql", "mysql_recovered"):
            # 首轮已触发。在下一轮到期约 0.5 秒前切换，不用故障中的数据库当作时钟。
            rounds = 2 if name in ("redis", "history", "mysql") else 1
            recovery_ms = None
            recovery_start = loop.time()
            print(datetime.now().isoformat(" ", timespec="milliseconds"), name, flush=True)
            if name == "redis":
                redis_link.disconnect()
            elif name == "mysql":
                mysql.disconnect()
            elif name == "history":
                cursor.execute("LOCK TABLES iot_point_history READ")
            try:
                deadline += rounds * 5
                while True:
                    # 故障解除后每 200 ms 直连取证，HTTP 检查仍在轮次中间执行。
                    status = None
                    while loop.time() < deadline - 0.5:
                        if name.endswith("_recovered") and recovery_ms is None:
                            if storage_ready(name, cursor, cache, before, start, watermark, backlog):
                                recovery_ms = round((loop.time() - recovery_start) * 1000)
                        if status is None and loop.time() >= deadline - 3.5:
                            status = await asyncio.to_thread(latest_status)
                        await asyncio.sleep(max(0, min(0.2, deadline - 0.5 - loop.time())))
                    after = latest(cache)
                    changed = sum(t > before.get(p, 0) for p, t in after.items())
                    if name in ("redis", "history", "mysql"):
                        break
                    # 网络恢复不代表客户端已重连。下一次注入前，要求两端都已有本阶段的完整新样本。
                    recovered = storage_ready("mysql_recovered", cursor, cache, before, start, watermark, backlog)
                    if recovered and changed == len(POINTS) and status == 200 and (name == "baseline" or recovery_ms is not None):
                        break
                    if name == "baseline" or rounds >= 8:
                        raise RuntimeError(f"{name} 未恢复全部点位，请检查 {LOG}")
                    print(f"第 {rounds} 轮仍在恢复，Redis 推进 {changed} 点，HTTP {status}", flush=True)
                    rounds += 1
                    deadline += 5
                before = after
                end = datetime.now()
                if name == "history":
                    # 仍持有读锁时逐个检查故障期 ID，解锁后据此判断哪一条真正补写成功。
                    lines = LOG.read_text(encoding="utf-8").splitlines()
                    blocked = {sid for line in lines if " : 采集样本 [" in line and local_time(line.split()[0]) >= start
                               for sid, _, _ in SAMPLE.findall(line)}
                    if len(blocked) != rounds * len(POINTS) or blocked & history_ids(cursor, watermark):
                        raise RuntimeError("历史表锁定期间样本 ID 数量或入库情况与预期不符")
                    if not no_retry:
                        backlog = blocked
                phases.append((name, rounds, start, end, changed, status, recovery_ms))
                print(f"最新值推进 {changed} 点，接口 HTTP {status}", flush=True)
                start = end
            finally:
                if name == "history":
                    cursor.execute("UNLOCK TABLES")
                mysql.blocked = redis_link.blocked = False
    return phases, backlog


def write_csv(name, rows):
    with (OUTPUT / name).open("w", newline="", encoding="utf-8-sig") as stream:
        writer = csv.DictWriter(stream, fieldnames=list(rows[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)


def check_phase(row, rounds, devices, samples, no_retry=False):
    name = row["phase"]
    attempts = rounds * len(DEVICES)
    generated_rounds = 0 if name == "mysql" else rounds
    expected = {
        "polls": attempts, "successes": generated_rounds * len(DEVICES),
        "generated": generated_rounds * len(POINTS),
        "stored": 0 if name == "history" and no_retry else generated_rounds * len(POINTS),
        "dropped": rounds * len(POINTS) if name == "history" and no_retry else 0,
        "redis_advanced": 0 if name in ("mysql", "redis") else len(POINTS),
        "latest_http": 503 if name in ("redis", "mysql") else 200,
        "failures": f"ERROR={attempts}" if name == "mysql" else "",
        "worker_rejected": 0,
    }
    if name == "history":
        expected["backfilled"] = 0 if no_retry else rounds * len(POINTS)
    for key, value in expected.items():
        if row[key] != value:
            raise RuntimeError(f"{name} 阶段 {key} 预期 {value}，实测 {row[key]}")
    if name == "redis":
        failed, skipped = row["redis_failed"], row["redis_skipped"]
        if min(failed, skipped) <= 0 or failed + skipped != row["generated"]:
            raise RuntimeError(f"Redis 降级统计异常，更新失败 {failed} 条，跳过 {skipped} 条")
    if {d["device_id"] for d in devices if d["poll_count"] == rounds} != set(DEVICES):
        raise RuntimeError(f"{name} 有设备未执行预期轮数")
    counts = Counter(point for _, _, point in samples)
    if any(counts[p] != generated_rounds for p in POINTS) or any(d != p // 100 for _, d, p in samples):
        raise RuntimeError(f"{name} 样本归属或点位数量异常")


def verify(cursor, watermark, phases, backlog, no_retry):
    # 在最后一轮恢复后统一核对，避免把异步写入延迟当成丢失。
    cursor.execute("SELECT sample_id,device_id,point_id,quality FROM iot_point_history WHERE id > %s", (watermark,))
    stored = {sid: (d, p, quality) for sid, d, p, quality in cursor}
    if len(stored) != cursor.rowcount:
        raise RuntimeError("历史表出现重复样本 ID")
    lines = LOG.read_text(encoding="utf-8").splitlines()
    metrics = [line for line in lines if MARKER in line]
    deliveries = [(local_time(line.split()[0]), SAMPLE.findall(line)) for line in lines if " : 采集样本 [" in line]
    rows, ledger, checks = [], [], []
    events = [(local_time(line.split()[0]), line.split(" : 存储指标,")[1].split(","))
              for line in lines if " : 存储指标," in line]
    for name, rounds, start, end, changed, status, recovery_ms in phases:
        summary, devices, _ = analyze(metrics, start, end)
        observed = [event for at, event in events if start <= at < end]
        samples = [(sid, int(d), int(p)) for at, batch in deliveries if start <= at < end for sid, d, p in batch]
        saved = 0
        for sid, device, point in samples:
            found = sid in stored
            if found and stored[sid] != (device, point, "GOOD"):
                raise RuntimeError(f"样本归属或质量不一致 {sid}")
            saved += found
            ledger.append(dict(phase=name, sample_id=sid, device_id=device, point_id=point, stored=int(found),
                               backfilled=int(found and sid in backlog)))
        rows.append(dict(phase=name, start_time=start.isoformat(" ", timespec="milliseconds"),
                         end_time=end.isoformat(" ", timespec="milliseconds"),
                         polls=summary["poll_count"], successes=summary["success_count"],
                         not_sampled=rounds * len(POINTS) - len(samples),
                         generated=len(samples), stored=saved, missing=len(samples) - saved,
                         backfilled=sum(sid in backlog and sid in stored for sid, _, _ in samples),
                         retry_attempts=sum(event[0] == "RETRY" for event in observed),
                         recovery_ms=recovery_ms,
                         redis_skipped=sum(int(event[1]) for event in observed if event[0] == "REDIS_SKIPPED"),
                         redis_failed=sum(int(event[1]) for event in observed if event[0] == "REDIS_FAILED"),
                         queue_peak=summary["queue_depth"], dropped=summary["history_dropped"],
                         worker_rejected=summary["worker_rejected"],
                         redis_advanced=changed, latest_http=status, failures=summary["failures"]))
        checks.append((rows[-1], rounds, devices, samples))
    write_csv("summary.csv", rows)
    if ledger:
        write_csv("samples.csv", ledger)
    ids = {item["sample_id"] for item in ledger}
    if len(ids) != len(ledger) or stored.keys() - ids:
        raise RuntimeError("样本标识重复或演示库中有其他进程写入")
    for check in checks:
        check_phase(*check, no_retry=no_retry)
    retries = sum(row["retry_attempts"] for row in rows)
    recovered = any(event[0] == "RECOVERED" for _, event in events)
    if no_retry and (retries or recovered):
        raise RuntimeError("关闭重试后仍出现重试或补写事件")
    if not no_retry and (not retries or not recovered):
        raise RuntimeError("未确认失败批次重试成功")
    if not any("Lock wait timeout exceeded" in line for line in lines):
        raise RuntimeError("未出现预期的历史表锁等待超时")
    print(f"三类存储故障验收通过，共生成 {len(ids)} 条，入库 {len(stored)} 条，结果见 {OUTPUT}")


@contextmanager
def demo_stores(read_timeout=5):
    # 仅联调需要可选依赖，离线测试不依赖数据库客户端。
    import pymysql
    import redis
    import yaml

    if os.getenv("SPRING_DATA_REDIS_URL"):
        raise RuntimeError("请在独立窗口运行，避免 Redis URL 覆盖验收专用端口")
    # 凭据按原文读取，避免纯数字密码被 YAML 自动转为整数。
    config = (SERVER / "src/main/resources/application.yml").read_text(encoding="utf-8")
    spring = yaml.load(config, Loader=yaml.BaseLoader)["spring"]
    with closing(pymysql.connect(host="mysql", database=DATABASE, charset="utf8mb4", autocommit=True,
                                 user=os.getenv("SPRING_DATASOURCE_USERNAME", spring["datasource"]["username"]),
                                 password=os.getenv("SPRING_DATASOURCE_PASSWORD", spring["datasource"]["password"]),
                                 connect_timeout=4, read_timeout=read_timeout)) as conn, conn.cursor() as cursor, \
            redis.Redis(host="redis", db=REDIS_DB, socket_timeout=3,
                        username=os.getenv("SPRING_DATA_REDIS_USERNAME"),
                        password=os.getenv("SPRING_DATA_REDIS_PASSWORD", spring["data"]["redis"]["password"])) as cache:
        cursor.execute("SET time_zone = '+08:00', lock_wait_timeout = 2")
        check_config(cursor)
        yield cursor, cache


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--no-retry", action="store_true", help="关闭历史重试，对照 7.4 的历史丢弃行为")
    args = parser.parse_args()
    OUTPUT.mkdir(exist_ok=True, parents=True)
    with demo_stores() as (cursor, cache):
        cursor.execute("SELECT COALESCE(MAX(id),0) FROM iot_point_history")
        watermark = cursor.fetchone()[0]
        phases, backlog = asyncio.run(exercise(cursor, cache, watermark, args.no_retry))
        verify(cursor, watermark, phases, backlog, args.no_retry)


if __name__ == "__main__":
    main()
