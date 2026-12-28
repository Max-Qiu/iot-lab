"""第 7 周 24 小时采集长跑。Windows 下独立运行，只管理本次创建的进程。"""

import argparse
import csv
import json
import os
import shutil
import socket
import subprocess
import sys
import time
import traceback
from contextlib import contextmanager
from datetime import datetime, timedelta
from pathlib import Path

from week07_report import MARKER, analyze, export, local_time, read_logs
from week07_storage import DATABASE, DEVICES, HOST, POINTS, REDIS_DB, ROOT, SERVER, demo_stores, latest, latest_status


RUNS = ROOT / ".week07-runs"
DAY = 24 * 3600
TARGET = 77003


def stamp(moment=None):
    return (moment or datetime.now()).isoformat(" ", timespec="milliseconds")


def plan(smoke):
    # 仅演练缩短时间，正式长跑保持原始采集周期和超时。
    first, second, duration = (5, 30, 10) if smoke else (6 * 3600, 18 * 3600, 30)
    return [(first, "3 offline"), (first + duration, "normal"),
            (second, "3 timeout"), (second + duration, "normal")]


def save(folder, state, **changes):
    state.update(changes, updated_at=stamp())
    tmp = folder / "status.tmp"
    tmp.write_text(json.dumps(state, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    # Windows 上读取进度的程序可能短暂占用目标文件。
    for attempt in range(10):
        try:
            tmp.replace(folder / "status.json")
            return
        except PermissionError:
            if attempt == 9:
                raise
            time.sleep(0.1)


def check_ports():
    for port in [18707, *range(15701, 15721)]:
        with socket.socket() as listener:
            listener.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
            listener.bind((HOST, port))


def interrupt(pid):
    """仅在临时帮助进程中附加到子进程独占的隐藏控制台。"""
    import ctypes
    kernel = ctypes.windll.kernel32
    kernel.FreeConsole()
    if not kernel.AttachConsole(pid):
        raise ctypes.WinError()
    try:
        if not kernel.SetConsoleCtrlHandler(None, True) or not kernel.GenerateConsoleCtrlEvent(0, 0):
            raise ctypes.WinError()
        time.sleep(0.3)
    finally:
        kernel.FreeConsole()


@contextmanager
def child(args, log):
    import psutil
    info = subprocess.STARTUPINFO()
    info.dwFlags |= subprocess.STARTF_USESHOWWINDOW
    info.wShowWindow = subprocess.SW_HIDE
    with log.open("wb") as stream:
        process = subprocess.Popen(args, cwd=log.parent, stdin=subprocess.DEVNULL, stdout=stream,
                                   stderr=subprocess.STDOUT, startupinfo=info,
                                   creationflags=subprocess.CREATE_NEW_CONSOLE)
    try:
        yield process
    finally:
        if process.poll() is None:
            # 先发 Ctrl+C，让 Spring 正常排空队列。虚拟环境启动器可能另有 Python 子进程。
            children = psutil.Process(process.pid).children(recursive=True)
            try:
                subprocess.run([sys.executable, "-c", f"from week07_soak import interrupt; interrupt({process.pid})"],
                               cwd=Path(__file__).parent, timeout=8, check=True,
                               creationflags=subprocess.CREATE_NO_WINDOW)
                process.wait(timeout=45)
            finally:
                for item in children:
                    if item.is_running():
                        item.terminate()
                if process.poll() is None:
                    process.kill()
                    process.wait()


def java_args(jar, mysql_address="mysql:3306"):
    url = (f"jdbc:mysql://{mysql_address}/{DATABASE}?useSSL=false&connectionTimeZone=%2B08:00"
           "&forceConnectionTimeZoneToSession=true&allowPublicKeyRetrieval=true")
    return ["java", "-jar", str(jar), f"--server.address={HOST}", "--server.port=18707",
            "--iot.collection.enabled=true", "--iot.control.writable=false", f"--spring.datasource.url={url}",
            "--spring.data.redis.host=redis", "--spring.data.redis.port=6379",
            f"--spring.data.redis.database={REDIS_DB}", "--logging.level.iot.metrics=DEBUG",
            "--spring.output.ansi.enabled=never", "--logging.charset.console=UTF-8"]


def healthy(*processes):
    for process in processes:
        if process.poll() is not None:
            raise RuntimeError(f"进程 {process.pid} 提前退出，退出码 {process.returncode}")


def warmup(sim, server, cursor, cache, before, watermark):
    for _ in range(120):
        healthy(sim, server)
        cursor.execute("SELECT COUNT(DISTINCT point_id) FROM iot_point_history WHERE id>%s AND quality='GOOD'",
                       (watermark,))
        if cursor.fetchone()[0] == len(POINTS):
            current = latest(cache)
            if all(current.get(p, 0) > before.get(p, 0) for p in POINTS) and latest_status() == 200:
                # 将统计边界移至两轮之间，避免切开一次批量上报。
                time.sleep(1.5)
                return
        time.sleep(0.25)
    raise RuntimeError("预热未通过，请核对专用后端日志、历史和 400 个点位的最新值")


def read_interval(stream):
    """按完整行增量读日志，留到下次读取的半行不能计入本次。"""
    polls = failures = dropped = 0
    peak = online = None
    while True:
        offset = stream.tell()
        line = stream.readline()
        if not line.endswith(b"\n"):
            stream.seek(offset)
            break
        _, marker, payload = line.decode("utf-8", errors="replace").partition(MARKER)
        if not marker:
            continue
        kind, *fields = payload.strip().split(",")
        if kind == "POLL":
            polls += 1
            failures += fields[-1] != "GOOD"
        elif kind == "HISTORY":
            if fields[0]:
                peak = max(peak or 0, int(fields[0]))
            dropped += int(fields[1])
        elif kind == "ONLINE":
            online = fields[0]
    return dict(polls=polls, failures=failures, queue_peak=peak, dropped=dropped, online=online)


def append_csv(path, row):
    header = not path.exists()
    with path.open("a", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=list(row), lineterminator="\n")
        if header:
            writer.writeheader()
        writer.writerow(row)


def tcp_counts(connections, mysql_port=3306):
    """只统计 Java 端已建立的 TCP 连接，排除监听、TIME_WAIT 和 HTTP 入站。"""
    counts = dict(mysql_tcp=0, redis_tcp=0, meter_tcp=0)
    for conn in connections:
        if conn.status != "ESTABLISHED" or not conn.raddr or conn.laddr.port == 18707:
            continue
        port = conn.raddr.port
        if port == mysql_port:
            counts["mysql_tcp"] += 1
        elif port == 6379:
            counts["redis_tcp"] += 1
        elif conn.raddr.ip == HOST and 15701 <= port <= 15720:
            counts["meter_tcp"] += 1
    return counts


def monitor(folder, state, sim, server, smoke):
    import psutil
    from week07_demo import set_fault

    java = psutil.Process(server.pid)
    duration = state["duration_seconds"]
    step = 5 if smoke else 60
    changes = plan(smoke)
    with (folder / "backend.log").open("rb") as stream:
        stream.seek(0, 2)
        start = datetime.now()
        origin = time.monotonic()
        save(folder, state, status="运行中", start=stamp(start), end=stamp(start + timedelta(seconds=duration)),
             elapsed_seconds=0, fault="normal", plan=changes.copy())
        due = step
        last = origin
        while True:
            healthy(sim, server)
            now = time.monotonic()
            elapsed = now - origin
            if (folder / "STOP").exists():
                raise RuntimeError("收到停止请求")
            if now - last > 90 or abs((datetime.now() - start).total_seconds() - elapsed) > 10:
                raise RuntimeError("检测到长时间挂起或时钟跳变，连续运行条件失效")
            last = now
            if elapsed >= due:
                interval = read_interval(stream)
                try:
                    connections = tcp_counts(java.net_connections(kind="tcp"))
                except (psutil.AccessDenied, OSError):
                    # 无权限时保留缺测，不能把读不到的连接数当作零。
                    connections = dict(mysql_tcp=None, redis_tcp=None, meter_tcp=None)
                sample = dict(at=stamp(), elapsed_seconds=int(elapsed), fault=state["fault"],
                              java_rss_mib=round(java.memory_info().rss / 2**20, 1),
                              java_threads=java.num_threads(), log_bytes=stream.tell(), **interval, **connections)
                append_csv(folder / "resources.csv", sample)
                save(folder, state, elapsed_seconds=int(elapsed), last_interval=sample)
                due += step
            if changes and elapsed >= changes[0][0]:
                _, command = changes.pop(0)
                set_fault(folder / "fault.txt", command)
                append_csv(folder / "changes.csv", dict(at=stamp(), command=command))
                save(folder, state, elapsed_seconds=int(elapsed), fault=command)
            if elapsed >= duration:
                return
            time.sleep(min(0.5, duration - elapsed))


@contextmanager
def ready_backend(folder, state, mysql_address="mysql:3306", extra_args=()):
    check_ports()
    if shutil.disk_usage(folder).free < 2 * 2**30:
        raise RuntimeError("本地运行目录可用空间不足 2 GiB")
    jar = folder / "server.jar"
    shutil.copyfile(SERVER / "target/iot-server-0.0.1-SNAPSHOT.jar", jar)
    args = [sys.executable, "-X", "utf8", "-u", str(Path(__file__).with_name("week07_demo.py").resolve()),
            "--fault-file", str(folder / "fault.txt")]
    with demo_stores() as (cursor, cache):
        before = latest(cache)
        cursor.execute("SELECT COALESCE(MAX(id),0) FROM iot_point_history")
        watermark = cursor.fetchone()[0]
    with child(args, folder / "simulator.log") as sim:
        for _ in range(100):
            healthy(sim)
            if "已启动 20 台" in (folder / "simulator.log").read_text(encoding="utf-8", errors="replace"):
                break
            time.sleep(0.1)
        else:
            raise RuntimeError("模拟器启动超时")
        with child([*java_args(jar, mysql_address), *extra_args], folder / "backend.log") as server:
            save(folder, state, status="预热中", simulator_pid=sim.pid, java_pid=server.pid, watermark=watermark)
            with demo_stores() as (cursor, cache):
                warmup(sim, server, cursor, cache, before, watermark)
            yield sim, server


def run(folder, state, smoke):
    with ready_backend(folder, state) as (sim, server):
        monitor(folder, state, sim, server, smoke)
        save(folder, state, status="排空历史队列", finished=stamp())


def fault_stats(lines, events):
    """用模拟器实际切换时刻分段，分别核对目标故障、旁路设备和恢复。"""
    switches = []
    for line in events:
        when, sep, mode = line.strip().partition(" 3 号电表切换为 ")
        if sep:
            switches.append((local_time(when), mode))
    if [mode for _, mode in switches] != ["offline", "normal", "timeout", "normal"]:
        raise RuntimeError("模拟器没有完整记录两次注入及恢复")
    faults = []
    for index, expected in [(0, "CONNECTION"), (2, "TIMEOUT")]:
        begin, mode = switches[index]
        end = switches[index + 1][0]
        faults.append(dict(mode=mode, start=stamp(begin), end=stamp(end), expected=expected, observed=0,
                           healthy_devices=set(), other_failures=0, recovery_ms=None))
    for line in lines:
        prefix, marker, data = line.partition(MARKER + "POLL,")
        if not marker:
            continue
        moment = local_time(prefix.split()[0])
        device, _, _, _, result = data.strip().split(",")
        for row, i in zip(faults, (0, 2)):
            begin, end = switches[i][0], switches[i + 1][0]
            if begin <= moment < end:
                if int(device) == TARGET:
                    row["observed"] += result == row["expected"]
                elif result == "GOOD":
                    row["healthy_devices"].add(device)
                else:
                    row["other_failures"] += 1
            elif (end <= moment < end + timedelta(seconds=60) and int(device) == TARGET
                  and result == "GOOD" and row["recovery_ms"] is None):
                row["recovery_ms"] = round((moment - end).total_seconds() * 1000)
    for row in faults:
        row["healthy_devices"] = len(row["healthy_devices"])
    return faults


def write_csv(path, rows):
    with path.open("w", encoding="utf-8-sig", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=list(rows[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)


def report(folder, state):
    start, end = map(local_time, (state["start"], state["end"]))
    logs = [folder / "backend.log"]
    summary, devices, timeline = analyze(read_logs(logs), start, end)
    export(folder, summary, devices, timeline)
    faults = fault_stats(read_logs(logs), read_logs([folder / "simulator.log"]))
    write_csv(folder / "faults.csv", faults)
    with demo_stores(read_timeout=600) as (cursor, _):
        # 主键范围顺序读取本次新增行，按采集时间排除预热及关闭阶段，避免逐点回表。
        cursor.execute("""SELECT device_id,point_id,COUNT(*),SUM(quality='GOOD'),SUM(quality='BAD'),
                                 MIN(collected_at),MAX(collected_at)
                          FROM iot_point_history FORCE INDEX (PRIMARY)
                          WHERE id>%s AND collected_at>=%s AND collected_at<%s
                          GROUP BY device_id,point_id ORDER BY device_id,point_id""",
                       (state["watermark"], start, end))
        points = [dict(device_id=d, point_id=p, samples=n, good=int(g), bad=int(b),
                       first=stamp(first), last=stamp(last)) for d, p, n, g, b, first, last in cursor]
    if not points:
        raise RuntimeError("统计窗口内没有历史样本")
    write_csv(folder / "points.csv", points)
    counts = {d["device_id"]: d["poll_count"] for d in devices}
    polls = summary["poll_count"]
    stored = sum(p["samples"] for p in points)
    bad = sum(p["bad"] for p in points)
    rounds = state["duration_seconds"] // 5
    gaps = sum(not row["poll_count"] for row in timeline)
    matches = {p["point_id"] for p in points} == POINTS and all(
        p["device_id"] == p["point_id"] // 100 and counts.get(p["device_id"]) == p["samples"] for p in points)
    unaffected = sum(d["device_id"] != TARGET and not d["failure_count"] and d["poll_count"] == rounds
                     for d in devices)
    faults_ok = all(f["observed"] and f["healthy_devices"] == 19 and f["other_failures"] == 0
                    and f["recovery_ms"] is not None for f in faults)
    checks = {"20 台设备均执行采集": set(counts) == set(DEVICES), "其余 19 台按计划全成功": unaffected == 19,
              "两次故障均触发并在一分钟内恢复": faults_ok, "无整段 10 秒空窗": not gaps,
              "400 点逐点条数与设备执行数一致": matches and stored == polls * 20,
              "队列无丢弃、工作池无拒绝": not summary["history_dropped"] and not summary["worker_rejected"],
              "结束时全部在线": summary["device_online_count"] == 20,
              "仅故障窗口出现预期失败": sum(f["observed"] for f in faults) == summary["failure_count"]}
    kind = "60 秒演练" if state["smoke"] else "24 小时长跑"
    verdict = "通过" if all(checks.values()) else "需复核"
    lines = [f"# 第 7 周 {kind} · {verdict}", "", f"采集窗口 [{state['start']}, {state['end']})，不含预热。",
             f"20 台每 5 秒计划执行 {rounds * 20:,} 次，实际 {polls:,} 次。故障退避可能跳过计划轮次。",
             f"成功率 {summary['poll_success_rate']:.5%}，P95 {summary['poll_latency_p95_ms']} ms，"
             f"最长 {summary['poll_latency_max_ms']} ms，10 秒空窗 {gaps} 个。",
             f"历史队列峰值 {summary['queue_depth']} 条，丢弃 {summary['history_dropped']} 条，"
             f"工作池拒绝 {summary['worker_rejected']} 次。",
             f"MySQL 入库 {stored:,} 条，GOOD {stored-bad:,} 条，BAD {bad:,} 条。"
             f"按实际执行次数 × 20 估算与入库相差 {polls*20-stored:,} 条，详见 [逐点核对](points.csv)。",
             "", "## 3 号电表故障", ""]
    for f in faults:
        ms = f["recovery_ms"] if f["recovery_ms"] is not None else "未观测到"
        lines.append(f"- {f['mode']} 期间观测到 {f['observed']} 次 {f['expected']}，"
                     f"其他设备成功 {f['healthy_devices']} 台、失败 {f['other_failures']} 次，恢复耗时（ms）{ms}。")
    lines += ["", "## 验收", ""] + [f"- [{'x' if ok else ' '}] {label}" for label, ok in checks.items()]
    lines += ["", "[汇总](summary.csv) · [分设备](devices.csv) · [10 秒时间序列](timeline.csv) · "
              "[故障](faults.csv) · [资源采样](resources.csv)"]
    (folder / "report.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    save(folder, state, status="演练结束" if state["smoke"] else "长跑结束", verdict=verdict,
         stored=stored, bad=bad, summary=summary, checks=checks)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    options = parser.add_mutually_exclusive_group()
    options.add_argument("--smoke", action="store_true", help="60 秒演练，不计入长跑")
    options.add_argument("--report", type=Path, help="为已完成采集的目录重新生成报表")
    args = parser.parse_args()
    if args.report:
        folder = args.report.resolve()
        state = json.loads((folder / "status.json").read_text(encoding="utf-8"))
        if "finished" not in state or state["elapsed_seconds"] < state["duration_seconds"]:
            parser.error("采集尚未完成，不能生成完整报告")
    else:
        folder = RUNS / (datetime.now().strftime("%Y%m%d-%H%M%S") + ("-smoke" if args.smoke else "-24h"))
        folder.mkdir(parents=True)
        state = dict(controller_pid=os.getpid(), smoke=args.smoke, duration_seconds=60 if args.smoke else DAY)
        save(folder, state, status="检查中")
        print(folder, flush=True)
    try:
        if not args.report:
            run(folder, state, args.smoke)
        save(folder, state, status="生成报告")
        report(folder, state)
    except BaseException:
        (folder / "error.log").write_text(traceback.format_exc(), encoding="utf-8")
        save(folder, state, status="报告或收尾失败" if "finished" in state else "已中断")
        raise


if __name__ == "__main__":
    main()
