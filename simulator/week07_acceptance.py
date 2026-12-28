"""第 7 周单台电表故障验收，使用 7.1 的 5 秒任务、7.2 的文件日志和本机只读接口。"""

import argparse
import csv
import json
import time
from datetime import datetime
from pathlib import Path
from urllib.request import urlopen

from week07_demo import FAULT_FILE, METER_COUNT, MODES, set_fault
from week07_report import MARKER, analyze, export, local_time, read_logs


def get(device, suffix=""):
    with urlopen(f"http://127.0.0.1:18707/api/devices/{device}{suffix}", timeout=3) as response:
        return json.load(response)


def next_round(device, previous):
    deadline = time.monotonic() + 15
    while time.monotonic() < deadline:
        points = get(device, "/latest")
        attempts = [p["lastAttemptAt"] for p in points]
        if len(points) == 20 and all(t and t > previous for t in attempts):
            return points, max(attempts)
        time.sleep(0.25)
    raise RuntimeError(f"设备 {device} 在 {previous} 之后未收到完整的新一轮样本")


def check_round(device, points, status, mode, index):
    # 逐点验证，避免故障点位数量相同、实际影响的读取块不同。
    failures = {}
    if mode == "offline":
        failures = dict.fromkeys(range(1, 21), "CONNECTION")
    elif mode == "exception":
        failures = dict.fromkeys(range(5, 13), "DEVICE_RESPONSE")
    elif mode == "dirty":
        failures = {13: "DECODE"}
    elif mode == "timeout" and index % 2 == 0:
        failures = dict.fromkeys(range(5, 13), "TIMEOUT")
        failures.update(dict.fromkeys(range(13, 21), "NOT_READ"))
    expected = "OFFLINE" if failures.get(5) in ("CONNECTION", "TIMEOUT") else "ONLINE"
    if status != expected:
        raise RuntimeError(f"{mode} 第 {index} 轮设备状态 {status}，预期 {expected}")
    actual = {p["pointId"] - device * 100: (p["lastQuality"], p["failureType"]) for p in points}
    for seq in range(1, 21):
        target = ("BAD", failures[seq]) if seq in failures else ("GOOD", None)
        if actual.get(seq) != target:
            raise RuntimeError(f"{mode} 第 {index} 轮点位 {seq} 得到 {actual.get(seq)}，预期 {target}")
    return len(failures)


def exercise(device, path):
    rows = []
    if path.exists() and path.read_text(encoding="utf-8-sig").strip() != "normal":
        raise RuntimeError("当前已有故障指令，请先恢复正常")
    # 等待真实的新样本，避开启动前 Redis 中保留的读数。
    points, previous = next_round(device, datetime.now().isoformat(" ", timespec="milliseconds"))
    check_round(device, points, get(device)["status"], "normal", 1)
    time.sleep(1.5)
    start = datetime.now()
    try:
        for fault in MODES:
            for mode, cycles in ((fault, 4 if fault == "timeout" else 2), ("normal", 1)):
                set_fault(path, "normal" if mode == "normal" else f"{device - 77000} {mode}")
                for index in range(1, cycles + 1):
                    points, previous = next_round(device, previous)
                    status = get(device)["status"]
                    bad = check_round(device, points, status, mode, index)
                    print(f"{previous} {mode} 第 {index} 轮，{status}，异常 {bad} 点", flush=True)
                    rows.append(dict(last_attempt_at=previous, mode=mode, status=status, bad_points=bad))
    finally:
        set_fault(path, "normal")
    # 等待同周期其余设备交付完成，再截取日志窗口。
    time.sleep(1.5)
    return start, datetime.now(), rows


def verify(log, output, device, start, end, rows):
    lines = []
    for line in read_logs([log]):
        prefix, marker, payload = line.partition(MARKER)
        if not marker:
            continue
        if payload.strip() == "BEGIN":
            lines = [line]
        elif start <= local_time(prefix.split()[0]) < end:
            lines.append(line)
    summary, devices, timeline = analyze(lines, start, end)
    healthy = {row["device_id"] for row in devices if row["device_id"] != device
               and row["device_id"] == row["task_id"] and row["poll_count"] == row["success_count"] == len(rows)
               and not row["retry_count"]}
    if len(devices) != METER_COUNT or healthy != set(range(77001, 77001 + METER_COUNT)) - {device}:
        raise RuntimeError(f"其他设备中只有 {len(healthy)} 台完成了全部 {len(rows)} 轮")
    if summary["history_dropped"] or summary["worker_rejected"]:
        raise RuntimeError("验收期间发生历史丢弃或工作池拒绝")
    polls = []
    for line in lines:
        payload = line.partition(MARKER)[2]
        if payload.startswith(f"POLL,{device},{device},"):
            _, _, _, retry, elapsed, result = payload.strip().split(",")
            polls.append((int(retry), int(elapsed) / 1000, result))
    errors = {"offline": "CONNECTION", "exception": "DEVICE_RESPONSE", "dirty": "DECODE", "timeout": "TIMEOUT"}
    for row, (retry, elapsed, result) in zip(rows, polls, strict=True):
        expected = errors[row["mode"]] if row["bad_points"] else "GOOD"
        if retry or result != expected:
            raise RuntimeError(f"采集指标与最新值不符，{row}，{result}")
        if row["mode"] == "delay" and elapsed < 300:
            raise RuntimeError(f"未观测到 300 ms 延时，实际 {elapsed} ms")
        row.update(poll_latency_ms=elapsed, result=result)
    export(output, summary, devices, timeline)
    with (output / "faults.csv").open("w", encoding="utf-8-sig", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=list(rows[0]), lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)
    print(f"验收通过，目标设备 {device}，其余 {len(healthy)} 台各成功 {len(rows)} 轮，结果见 {output}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--meter", type=int, choices=range(1, METER_COUNT + 1), default=3, help="目标电表序号")
    parser.add_argument("--fault-file", type=Path, default=FAULT_FILE, help="与模拟器使用同一故障开关")
    parser.add_argument("--log", type=Path, default=FAULT_FILE.parent / "week07-metrics.log", help="当前后端指标日志")
    parser.add_argument("--output", type=Path, default=FAULT_FILE.parent / "week07-faults", help="验收输出目录")
    args = parser.parse_args()
    if not args.log.is_file():
        parser.error("请先按 7.2 启动后端并开启指标日志")
    target = 77000 + args.meter
    begin, finish, records = exercise(target, args.fault_file)
    print(f"对账时间范围 [{begin.isoformat(' ', timespec='milliseconds')}, {finish.isoformat(' ', timespec='milliseconds')})")
    verify(args.log, args.output, target, begin, finish, records)
