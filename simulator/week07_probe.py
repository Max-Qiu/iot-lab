"""7.7 连接补测。仅暂停专用后端到 MySQL 的本机转发，保留采集与调度证据。"""

import asyncio
import shutil
import subprocess
import threading
import time
from collections import Counter, defaultdict
from contextlib import AsyncExitStack
from datetime import datetime

from week07_report import local_time, read_logs
from week07_soak import RUNS, append_csv, healthy, ready_backend, save, stamp, tcp_counts, write_csv
from week07_storage import DEVICES, HOST, StorageLink


class PausedLink(StorageLink):
    """不关闭共享数据库或改动连接池。挂起时每个方向最多额外暂存一次读取。"""

    def __init__(self):
        super().__init__("mysql", 3306)
        self.paused = threading.Event()

    async def pipe(self, reader, writer):
        try:
            while data := await reader.read(65536):
                while self.paused.is_set():
                    await asyncio.sleep(0.02)
                writer.write(data)
                await writer.drain()
        finally:
            writer.close()


def task_stats(lines, start, end):
    """只统计预热后、关闭前的触发和执行，区分排队与实际执行耗时。"""
    counts = defaultdict(Counter)
    for line in lines:
        prefix, _, message = line.partition(" : ")
        kind, *values = message.strip().split(",")
        if kind not in ("采集触发", "采集执行") or not start <= local_time(prefix.split()[0]) < end:
            continue
        device, _, _, planned, _, actual, value, result = values
        stats = counts[int(device)]
        if kind == "采集触发":
            stats["triggers"] += 1
            stats["merged"] += result == "MERGED"
        else:
            stats["executions"] += 1
            stats["max_wait_ms"] = max(stats["max_wait_ms"], int(actual) - int(planned))
            stats["max_execution_us"] = max(stats["max_execution_us"], int(value))
    return [dict(device_id=d, triggers=counts[d]["triggers"], merged=counts[d]["merged"],
                 executions=counts[d]["executions"], max_wait_ms=counts[d]["max_wait_ms"],
                 max_execution_ms=counts[d]["max_execution_us"] / 1000) for d in DEVICES]


def measure(folder, link, port):
    import psutil

    args = ["--logging.level.com.maxqiu.iotlab.server.service.CollectionScheduler=DEBUG",
            "--logging.level.com.zaxxer.hikari.pool.HikariPool=DEBUG"]
    state = {}
    with ready_backend(folder, state, f"{HOST}:{port}", args) as (sim, server):
        java = psutil.Process(server.pid)
        start = time.monotonic()
        save(folder, state, status="补测中", start=stamp())
        try:
            for second in range(60):
                time.sleep(max(0, start + second - time.monotonic()))
                healthy(sim, server)
                if second == 10:
                    link.paused.set()
                    save(folder, state, paused_at=stamp())
                if second == 29:
                    link.paused.clear()
                    save(folder, state, resumed_at=stamp())
                phase = "baseline" if second < 10 else "pause" if second < 29 else "recovery"
                row = dict(at=stamp(), elapsed_ms=round((time.monotonic() - start) * 1000), phase=phase,
                           **tcp_counts(java.net_connections(kind="tcp"), port))
                append_csv(folder / "connections.csv", row)
                if second in (19, 26):
                    with (folder / f"threads-{second}.log").open("wb") as log:
                        subprocess.run(["jcmd", str(server.pid), "Thread.print"], stdout=log, stderr=subprocess.STDOUT,
                                       timeout=5, check=True, creationflags=subprocess.CREATE_NO_WINDOW)
            time.sleep(max(0, start + 60 - time.monotonic()))
            healthy(sim, server)
            save(folder, state, status="补测结束", end=stamp())
        finally:
            link.paused.clear()
    tasks = task_stats(read_logs([folder / "backend.log"]), local_time(state["start"]), local_time(state["end"]))
    write_csv(folder / "tasks.csv", tasks)
    print(f"触发 {sum(t['triggers'] for t in tasks)} 次，执行 {sum(t['executions'] for t in tasks)} 次，"
          f"合并 {sum(t['merged'] for t in tasks)} 次")


async def main():
    if not shutil.which("jcmd"):
        raise RuntimeError("补测需要 JDK 的 jcmd")
    folder = RUNS / datetime.now().strftime("%Y%m%d-%H%M%S-probe")
    folder.mkdir(parents=True)
    print(folder, flush=True)
    async with AsyncExitStack() as stack:
        link = PausedLink()
        port = await link.listen(stack)
        # 同步预热、线程采样和进程收尾均移出转发事件循环。
        await asyncio.to_thread(measure, folder, link, port)


if __name__ == "__main__":
    asyncio.run(main())
