"""把 Week03RunIT 的最近一次运行导出为逐次记录，使用 Python 标准库即可。"""

import argparse
import csv
import math
import re
from collections import Counter, defaultdict
from datetime import datetime, timedelta, timezone
from decimal import Decimal
from pathlib import Path
from statistics import mean

ROOT = Path(__file__).resolve().parents[1]
TARGET = ROOT / "backend" / "iot-server" / "target"


def sample_epoch_ms(value):
    # 新样本使用无后缀的北京时间，兼容旧日志中带 Z 或偏移量的采集时间。
    moment = datetime.fromisoformat(value.replace("Z", "+00:00"))
    if moment.tzinfo is None:
        moment = moment.replace(tzinfo=timezone(timedelta(hours=8)))
    return round(moment.timestamp() * 1000)


def beijing(ms):
    return datetime.fromtimestamp(ms / 1000, timezone(timedelta(hours=8))).isoformat(timespec="milliseconds")


def percentile(values):
    return sorted(values)[math.ceil(len(values) * 0.95) - 1] if values else None


def write_csv(path, header, rows):
    with path.open("w", encoding="utf-8-sig", newline="") as stream:
        writer = csv.writer(stream, lineterminator="\n")
        writer.writerow(header)
        writer.writerows(rows)


def read_run(path):
    # Spring 追加写文件。仅选最后一个 BEGIN，避免把旧结果或未完成的运行混在一起。
    lines = path.read_text(encoding="utf-8").splitlines()
    start = max(i for i, line in enumerate(lines) if "验收事件,BEGIN," in line)
    run = defaultdict(list)
    for line in lines[start:]:
        moment, _, content = line.partition(" : ")
        fields = content.split(",")
        if fields[0] == "验收事件":
            run["events"].append((fields[1], int(fields[2])))
        elif fields[0] in {"电流任务", "验收设备", "采集触发", "采集执行", "电表请求", "会话占用"}:
            run[fields[0]].append(fields[1:])
        elif content.startswith("采集样本 "):
            logged = round(datetime.fromisoformat(moment.split()[0]).timestamp() * 1000)
            run["samples"].append((logged, content))
        elif " ERROR " in moment or "工作池已满" in content or "重试调度被拒绝" in content:
            run["errors"].append(line)
        if fields[:2] == ["验收事件", "CLEAN"]:
            break
    return run


def timeline(run, start, end):
    # 一次性重试与周期触发可能处于同一毫秒，用重试序号区分。
    results = {}
    for device, task, interval, plan, retry, actual, us, state in run["采集执行"]:
        key = (device, task, plan, retry)
        if key in results:
            raise ValueError(f"重复执行 {key}")
        results[key] = int(actual), int(us) / 1000, state
    timeline = []
    for device, task, interval, plan, retry, arrived, queue, state in run["采集触发"]:
        if not start <= int(plan) < end:
            continue
        key = (device, task, plan, retry)
        actual, duration, result = results.get(key, (None, None, "CLEARED" if state == "PENDING" else state))
        timeline.append(dict(device=int(device), task=int(task), interval=int(interval), plan=int(plan),
                             retry=int(retry), arrived=int(arrived), depth=int(queue), actual=actual,
                             duration=duration, result=result))
    return sorted(timeline, key=lambda row: (row["plan"], row["task"]))


def export_trace(out, rows, events):
    write_csv(out / "trace.csv",
              ["device_id", "task_id", "interval_ms", "planned_beijing", "retry_no", "triggered_beijing",
               "queue_depth", "started_beijing", "start_delay_ms", "elapsed_ms", "result"],
              ([r["device"], r["task"], r["interval"], beijing(r["plan"]), r["retry"], beijing(r["arrived"]),
                r["depth"], beijing(r["actual"]) if r["actual"] else "",
                r["actual"] - r["plan"] if r["actual"] else "", r["duration"], r["result"]] for r in rows))
    write_csv(out / "events.csv", ["event", "time_beijing", "offset_ms"],
              ([name, beijing(ms), ms - events["START"]] for name, ms in events.items()))


def task_stats(rows):
    normal = [r for r in rows if not r["retry"]]
    started = [r for r in normal if r["actual"]]
    # 排除非连续的计划轮次，故障期间的空档另行统计。
    errors = [abs(b["actual"] - a["actual"] - b["interval"])
              for a, b in zip(started, started[1:]) if b["plan"] - a["plan"] == b["interval"]]
    delays = [r["actual"] - r["plan"] for r in started]
    elapsed = [r["duration"] for r in rows if r["result"] == "COMPLETED"]
    counts = Counter(r["result"] for r in rows)
    return [len(normal), len(started), len(rows) - len(normal), counts["COMPLETED"],
            counts["MERGED"], counts["BACKOFF"], counts["CLEARED"], max(r["depth"] for r in rows),
            percentile(delays), max(delays), percentile(errors), max(errors, default=None),
            round(mean(elapsed), 3), percentile(elapsed), max(elapsed)]

def samples(run, start, end):
    ids = set()
    values = Counter()
    good = defaultdict(list)
    pattern = re.compile(r"PointSample\[sampleId=([^,]+), deviceId=(\d+), pointId=\d+, value=([^,]+), "
                         r"raw=([^,]+), quality=(\w+), collectedAt=([^,]+), failureType=([^,]+),")
    for logged, line in run["samples"]:
        if start <= logged < end:
            matches = pattern.findall(line)
            if not matches:
                raise ValueError("无法解析交付样本")
            for uid, device, value, raw, quality, at, failure in matches:
                if uid in ids:
                    raise ValueError(f"重复交付样本 {uid}")
                ids.add(uid)
                values[(raw, quality, failure)] += 1
                if quality == "GOOD":
                    expected = {"08 9D": Decimal("220.5"), "02 0B": Decimal("5.23")}
                    if Decimal(value) != expected[raw] or failure != "null":
                        raise ValueError(f"无效读数 {line}")
                    good[int(device)].append(sample_epoch_ms(at))
                elif quality != "BAD" or value != "null" or failure == "null":
                    raise ValueError(f"无效质量 {line}")
    print("样本校验", len(ids), dict(values))
    return good


def verify(run, events, rows):
    devices = {int(i): (int(d), int(t), int(port)) for i, d, t, port in run["验收设备"]}
    current = int(run["电流任务"][0][0])
    start, end = events["START"], events["END"]
    down, up = events["OFFLINE"], events["ONLINE"]
    failed_id = devices[5][0]
    if len(devices) != 5 or end - start < 599990 or run["errors"]:
        raise ValueError(f"检查设备数、运行时长及日志异常 {run['errors'][:3]}")
    good = samples(run, start, end)
    ranges = defaultdict(list)
    for device, mode, entered, left in run["会话占用"]:
        ranges[int(device)].append((int(entered), int(left)))
    for device, intervals in ranges.items():
        intervals.sort()
        if any(b[0] < a[1] for a, b in zip(intervals, intervals[1:])):
            raise ValueError(f"设备 {device} 会话重叠")
    if set(ranges) != {d for d, _, _ in devices.values()}:
        raise ValueError("实际采集设备范围与本次测试不一致")
    print("各设备会话次数（含预热与手动），无重叠", {k: len(v) for k, v in sorted(ranges.items())})

    for i, (device, task, port) in devices.items():
        main = [r for r in rows if r["task"] == task and not r["retry"]]
        if len(main) != 600 or any(b["plan"] - a["plan"] != 1000 for a, b in zip(main, main[1:])):
            raise ValueError(f"设备 {device} 计划周期不连续")
        if i < 5:
            if any(r["result"] != "COMPLETED" for r in main):
                raise ValueError(f"健康设备 {device} 存在未完成的轮次")
            live = [r for r in main if down <= r["actual"] < up]
            print(f"设备 {i} 故障窗口常规任务成功 {len(live)} 次")
    voltage = [r for r in rows if r["task"] == devices[1][1]]
    amperes = [r for r in rows if r["task"] == current]
    if not amperes or any(r["result"] != "COMPLETED" for r in amperes):
        raise ValueError("电流任务出现漏采")
    for interval, origin in [(5000, events["SPLIT"]), (2000, events["CHANGE"])]:
        scheduled = [r["plan"] for r in amperes if r["interval"] == interval]
        if not scheduled or any(b - a != interval for a, b in zip(scheduled, scheduled[1:])):
            raise ValueError(f"电流任务周期异常 {interval}")
        print(f"电流周期 {interval} ms，首次计划距提交 {scheduled[0] - origin} ms，末次距启动 {scheduled[-1] - start} ms")
    if any(r["interval"] == 5000 and r["plan"] > events["CHANGE"] for r in amperes):
        raise ValueError("改频后仍有旧周期")
    requests = Counter((int(a), int(n)) for p, ms, a, n, drop in run["电表请求"]
                       if int(p) == devices[1][2] and start <= int(ms) < end)
    joined = sum(r["actual"] < events["SPLIT"] for r in voltage)
    if requests != {(0, 2): joined, (0, 1): len(voltage) - joined, (1, 1): len(amperes)}:
        raise ValueError(f"拆分前后 FC03 请求数量异常 {requests}")
    print("设备 1 请求（起始地址，寄存器数）", dict(requests))
    for i, (device, task, port) in devices.items():
        completed = sum(r["task"] == task and r["result"] == "COMPLETED" for r in rows)
        expected = completed + joined + len(amperes) if i == 1 else completed * 2
        if len(good[device]) != expected:
            raise ValueError(f"设备 {device} 应交付 {expected} 条有效样本，实际交付 {len(good[device])} 条")

    outage = [r for r in rows if r["device"] == failed_id]
    recovered = min(at for at in good[failed_id] if at >= up)
    print(f"设备 5 实际中断 {up - down} ms，恢复至首个有效样本 {recovered - up} ms")
    print("手动采集等待至报错", next(v for k, v in events.items() if k.startswith("MANUAL_") and k != "MANUAL_BEGIN")
          - events["MANUAL_BEGIN"], "ms")
    resumed = [r for r in outage if r["actual"] and r["actual"] >= up and r["result"] == "COMPLETED"]
    for r in outage:
        if r["actual"] and r["result"] != "COMPLETED":
            print("故障尝试", r["actual"] - start, "ms", r["retry"], r["result"], r["duration"], "ms")
    print("恢复后前五次开始时间（相对恢复监听，毫秒）", [r["actual"] - up for r in resumed[:5]])
    if not any(r["retry"] for r in outage) or len(resumed) < 5 or any(
            b["plan"] - a["plan"] != 1000 for a, b in zip(resumed[1:], resumed[2:])):
        raise ValueError("缺少重试或恢复后周期异常")


def chart(out, rows, events):
    """按实际开始时刻分桶，故障期间不把跳过的计划轮次画成成功采集。"""
    start = events["START"]
    groups = defaultdict(Counter)
    for r in rows:
        key = r["device"], r["task"]
        if r["result"] == "COMPLETED":
            groups[key][(r["actual"] - start) // 10000] += 1
    parts = ['<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1040 454" width="1040" height="454">',
             '<title>五台设备的自动采集完成次数，每格十秒</title>',
             '<rect width="1040" height="454" rx="14" fill="#f7f9fc"/>',
             '<g font-family="Microsoft YaHei, Noto Sans CJK SC, sans-serif" fill="#17324a">']
    def label(x, y, content, size=14, color="#17324a", anchor="start"):
        parts.append(f'<text x="{x}" y="{y}" font-size="{size}" fill="{color}" text-anchor="{anchor}">{content}</text>')

    label(30, 37, "五台电表  /  自动采集完成次数", 22)
    label(30, 63, "每格 10 秒，满格 10 次。按实际开始时刻归入各格，手动请求不计入。", 14, "#49647c")
    label(1004, 105, "总计", 14, anchor="end")
    left, step = 158, 13
    for minute in range(11):
        x = left + minute * step * 6
        label(x, 405, f"{minute} 分", 12, "#49647c", "middle")
        parts.append(f'<path d="M{x} 119 V385" stroke="#d9e1e9"/>')
    for index, (key, counts) in enumerate(sorted(groups.items())):
        y = 152 + 45 * index
        device, task = key
        label(30, y - 10, f"设备 {device} · 任务 {task}", 13)
        label(1004, y - 10, sum(counts.values()), 14, anchor="end")
        color = "#107e83" if index != 1 else "#3462be"
        for slot in range(60):
            x = left + step * slot + 1
            count = counts[slot]
            height = count * 3
            parts.append(f'<path d="M{x} {y}h11v-30h-11z" fill="#e5ebf1"/>')
            if count:
                parts.append(f'<path d="M{x} {y}h11v-{height}h-11z" fill="{color}"><title>'
                             f'{slot*10}–{slot*10+10} 秒，{count} 次</title></path>')
    for event, text, color in [("SPLIT", "拆分电流", "#3462be"), ("CHANGE", "改为 2 秒", "#3462be"),
                               ("OFFLINE", "断线", "#bd4d22"), ("ONLINE", "恢复监听", "#bd4d22")]:
        x = round(left + (events[event] - start) / 10000 * step, 1)
        label(x, 104, text, 13, color, "middle")
        parts.append(f'<path d="M{x} 110 V385" stroke="{color}" stroke-dasharray="3 4"/>')
    label(30, 436, "蓝色为独立电流任务。恢复监听后，采集器仍可能在等待退避结束。", 13, "#49647c")
    parts.append("</g></svg>")
    with (out / "timeline.svg").open("w", encoding="utf-8", newline="\n") as stream:
        stream.write("\n".join(parts) + "\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--log", type=Path, default=TARGET / "week03-run.log")
    parser.add_argument("--out", type=Path, default=TARGET / "week03")
    args = parser.parse_args()
    run = read_run(args.log)
    events = dict(run["events"])
    if "CLEAN" not in events or "END" not in events:
        raise ValueError("最近一次运行未完成，先检查 Maven 测试结果")
    rows = timeline(run, events["START"], events["END"])
    args.out.mkdir(parents=True, exist_ok=True)
    export_trace(args.out, rows, events)
    groups = defaultdict(list)
    for row in rows:
        groups[(row["device"], row["task"], row["interval"])].append(row)
    summary = [[*key, *task_stats(group)] for key, group in sorted(groups.items())]
    header = ["device_id", "task_id", "interval_ms", "planned", "started", "retries", "completed",
              "merged", "backoff", "cleared", "queue_max", "delay_p95_ms", "delay_max_ms",
              "period_error_p95_ms", "period_error_max_ms", "mean_ms", "p95_ms", "max_ms"]
    write_csv(args.out / "summary.csv", header, summary)
    for row in [header, *summary]:
        print(*row)
    verify(run, events, rows)
    chart(args.out, rows, events)


if __name__ == "__main__":
    main()
