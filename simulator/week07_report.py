"""按自动采集尝试统计第 7 周指标，仅读取 Spring Boot 的 UTF-8 文件日志。"""

import argparse
import csv
import gzip
import math
from collections import Counter, defaultdict
from dataclasses import dataclass, field
from datetime import datetime, timedelta
from pathlib import Path


MARKER = " : 采集指标,"
STEP = timedelta(seconds=10)


@dataclass
class Polls:
    latency_us: list[int] = field(default_factory=list)
    results: Counter = field(default_factory=Counter)
    retries: int = 0

    def add(self, retry, elapsed, result):
        self.latency_us.append(elapsed)
        self.results[result] += 1
        self.retries += retry > 0

    def summary(self):
        times = sorted(self.latency_us)
        count = len(times)
        good = self.results["GOOD"]
        return {
            "poll_count": count, "success_count": good, "failure_count": count - good,
            "retry_count": self.retries,
            "poll_success_rate": round(good / count, 8) if count else None,
            "poll_latency_ms": round(sum(times) / count / 1000, 3) if count else None,
            "poll_latency_p95_ms": times[math.ceil(count * 0.95) - 1] / 1000 if count else None,
            "poll_latency_max_ms": times[-1] / 1000 if count else None,
            "failures": " ".join(f"{k}={v}" for k, v in sorted(self.results.items()) if k != "GOOD"),
        }


@dataclass
class Window:
    polls: Polls = field(default_factory=Polls)
    history_peak: int | None = None
    worker_peak: int | None = None
    dropped: int = 0
    rejected: int = 0
    online: int | None = None
    online_min: int | None = None
    unknown: int = 0

    def observe(self, kind, values):
        if kind == "ONLINE":
            value, = values
            if value == "UNKNOWN":
                self.unknown += 1
                self.online = None
            else:
                self.online = int(value)
                self.online_min = self.online if self.online_min is None else min(self.online_min, self.online)
        elif kind == "HISTORY":
            depth, lost = values
            if depth:
                self.history_peak = max(self.history_peak or 0, int(depth))
            self.dropped += int(lost)
        elif kind == "WORKERS":
            depth, rejected = map(int, values)
            self.worker_peak = max(self.worker_peak or 0, depth)
            self.rejected += rejected
        else:
            raise ValueError(f"未知指标 {kind}")

    def summary(self):
        return {
            **self.polls.summary(),
            "queue_depth": self.history_peak, "worker_queue_depth": self.worker_peak,
            "history_dropped": self.dropped, "worker_rejected": self.rejected,
            "device_online_count": self.online, "device_online_min": self.online_min,
            "online_unknown_count": self.unknown,
        }


def local_time(text):
    moment = datetime.fromisoformat(text)
    return moment.astimezone().replace(tzinfo=None) if moment.tzinfo else moment


def read_logs(paths):
    # 轮转文件按传入顺序流式解压，不把整天的日志读进内存。
    for path in paths:
        opener = gzip.open if path.suffix == ".gz" else open
        with opener(path, "rt", encoding="utf-8-sig") as stream:
            yield from stream


def analyze(lines, start=None, end=None):
    if start and end and start >= end:
        raise ValueError("结束时间必须晚于开始时间")
    origin = None
    for line_no, line in enumerate(lines, 1):
        prefix, marker, payload = line.partition(MARKER)
        if not marker:
            continue
        try:
            moment = local_time(prefix.split()[0])
            kind, *values = payload.strip().split(",")
            if kind == "BEGIN":
                # 文件可能追加多次启动记录。每次重新开始，避免合并两个进程的计数。
                origin = max(start, moment) if start else moment
                total = Window()
                devices = defaultdict(Polls)
                windows = defaultdict(Window)
                last = None
                continue
            if origin is None or moment < origin or (end and moment >= end):
                continue
            last = max(last or moment, moment)
            bucket = windows[(moment - origin) // STEP]
            if kind == "POLL":
                device, task, retry, elapsed, result = values
                for polls in (total.polls, bucket.polls, devices[int(device), int(task)]):
                    polls.add(int(retry), int(elapsed), result)
            else:
                total.observe(kind, values)
                bucket.observe(kind, values)
        except (IndexError, ValueError) as error:
            raise ValueError(f"第 {line_no} 行指标格式错误，{error}") from error

    if origin is None:
        raise ValueError("缺少采集指标 BEGIN，请启用 iot.metrics 的 DEBUG 日志并使用包含启动记录的文件")
    if last is None:
        raise ValueError("最后一次启动在所选时间内没有指标")
    # 没有执行记录的窗口保留空成功率和空延迟，防止停采在曲线上消失。
    timeline = []
    stop = end or (last + timedelta(milliseconds=1))
    for index in range(math.ceil((stop - origin) / STEP)):
        stamp = (origin + index * STEP).isoformat(" ", timespec="milliseconds")
        timeline.append({"window_start": stamp, **windows[index].summary()})
    detail = [{"device_id": d, "task_id": t, **stats.summary()} for (d, t), stats in sorted(devices.items())]
    return total.summary(), detail, timeline


def export(output, summary, devices, timeline):
    output.mkdir(parents=True, exist_ok=True)
    for name, columns, rows in (
        ("summary", list(summary), [summary]),
        ("devices", ["device_id", "task_id", *Polls().summary()], devices),
        ("timeline", list(timeline[0]), timeline),
    ):
        with (output / f"{name}.csv").open("w", newline="", encoding="utf-8-sig") as stream:
            writer = csv.DictWriter(stream, fieldnames=columns, lineterminator="\n")
            writer.writeheader()
            writer.writerows(rows)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("logs", type=Path, nargs="+", help="按时间从早到晚传入后端日志，可含 .gz 归档")
    parser.add_argument("--start", type=local_time, help="北京时间起点，包含")
    parser.add_argument("--end", type=local_time, help="北京时间终点，不包含")
    parser.add_argument("--output", type=Path, help="CSV 输出目录，默认在日志同目录的 week07-report 下")
    args = parser.parse_args()
    output = args.output or args.logs[-1].parent / "week07-report"
    try:
        summary, devices, timeline = analyze(read_logs(args.logs), args.start, args.end)
        export(output, summary, devices, timeline)
    except (OSError, ValueError) as error:
        parser.error(str(error))
    rate = summary["poll_success_rate"]
    print(f"执行 {summary['poll_count']} 次，成功率 {rate:.2%}" if rate is not None else "未执行采集")
    for label, key in (("耗时 P95（毫秒）", "poll_latency_p95_ms"), ("历史队列观测峰值", "queue_depth"),
                       ("最近在线设备数", "device_online_count")):
        print(label, summary[key] if summary[key] is not None else "—")
    print("统计结果已写入", output)


if __name__ == "__main__":
    main()
