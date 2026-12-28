"""按正式长跑的计时窗口汇总资源和慢采集，可选只读核对历史增长。"""

import argparse
import csv
import json
import math
from datetime import timedelta
from pathlib import Path
from statistics import median

from week07_report import MARKER, Polls, local_time, read_logs
from week07_soak import stamp, write_csv
from week07_storage import ROOT, demo_stores


def percentile(values, fraction):
    return sorted(values)[math.ceil(len(values) * fraction) - 1] if values else None


def metrics(lines, start, hours):
    """按实际完成时间分桶，区间左闭右开。保留所有耗时达到一秒的任务，包括成功任务。"""
    groups = [Polls() for _ in range(hours)]
    warnings = [0] * hours
    slow = []
    for line in lines:
        prefix, marker, record = line.partition(MARKER + "POLL,")
        if not marker and "Failed to validate connection" not in line:
            continue
        at = local_time(prefix.split()[0])
        index = (at - start) // timedelta(hours=1)
        if not 0 <= index < hours:
            continue
        if not marker:
            warnings[index] += 1
            continue
        device, task, retry, duration, result = record.strip().split(",")
        us = int(duration)
        groups[index].add(int(retry), us, result)
        if us >= 1_000_000:
            slow.append(dict(completed_at=stamp(at), device_id=int(device), task_id=int(task),
                             duration_ms=us / 1000, result=result))
    return groups, warnings, slow


def hourly_stats(resources, groups, warnings, start):
    # 第 60 次采样描述刚结束的第一个小时。同理，第 1440 次属于第 24 小时。
    if len(resources) != 60 * len(groups) or any(
            int(row["elapsed_seconds"]) // 60 != n for n, row in enumerate(resources, 1)):
        raise ValueError("分钟资源记录缺失、重复或顺序异常")
    rows = []
    for index, group in enumerate(groups):
        hour = resources[index * 60:(index + 1) * 60]
        data = dict(hour_no=index + 1, start=stamp(start + timedelta(hours=index)))
        for key in ("java_threads", "java_rss_mib", "mysql_tcp", "redis_tcp", "meter_tcp"):
            series = [float(r[key]) for r in hour if r.get(key) not in (None, "")]
            if series:
                data.update({key + "_min": min(series), key + "_median": round(median(series), 2),
                             key + "_max": max(series)})
            elif key in ("java_threads", "java_rss_mib"):
                raise ValueError(f"缺少资源列 {key}")
            if key.endswith("_tcp"):
                data[key + "_samples"] = len(series)
                for stat in ("min", "median", "max"):
                    data.setdefault(key + "_" + stat, None)
        times = group.latency_us
        p99 = percentile(times, 0.99)
        rows.append(dict(**data, **group.summary(), p99_ms=p99 / 1000 if times else None,
                         slow_1s=sum(t >= 1_000_000 for t in times), slow_5s=sum(t >= 5_000_000 for t in times),
                         validation_warnings=warnings[index]))
    return rows


def growth(start, end, expected_rows):
    script = (ROOT / "sql/acceptance/week07-07.sql").read_text(encoding="utf-8")
    results = []
    with demo_stores(read_timeout=300) as (cursor, _):
        cursor.execute("SET @since=%s, @until=%s", (start, end))
        for statement in script.split(";"):
            sql = "\n".join(line for line in statement.splitlines() if not line.strip().startswith("--")).strip()
            if sql.startswith("SELECT"):
                cursor.execute(sql)
                columns = [field[0] for field in cursor.description]
                results.append([dict(zip(columns, row)) for row in cursor])
    size, counts, hours = results
    table = {**size[0], **counts[0]}
    table["checked_at"] = stamp(table["checked_at"])
    if (table["run_rows"] != expected_rows or sum(row["samples"] for row in hours) != expected_rows
            or [row["hour_no"] for row in hours] != list(range(1, 25))):
        raise ValueError("历史数据与该次长跑报告不符，请核对统计窗口和演示库")
    return table, hours


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run", type=Path, help="7.6 正式长跑目录")
    parser.add_argument("--database", action="store_true", help="额外查询演示库，整表空间为执行时快照")
    args = parser.parse_args()
    state = json.loads((args.run / "status.json").read_text(encoding="utf-8"))
    start, end = local_time(state["start"]), local_time(state["end"])
    if state.get("elapsed_seconds") != 86400 or end - start != timedelta(days=1) or "summary" not in state:
        parser.error("请选择已完成统计的 24 小时目录")
    with (args.run / "resources.csv").open(encoding="utf-8-sig") as stream:
        resources = list(csv.DictReader(stream))
    groups, warnings, slow = metrics(read_logs([args.run / "backend.log"]), start, 24)
    rows = hourly_stats(resources, groups, warnings, start)
    times = [t for g in groups for t in g.latency_us]
    for key in ("poll_count", "success_count", "failure_count"):
        if sum(row[key] for row in rows) != state["summary"][key]:
            parser.error(f"{key} 与长跑汇总不符")
    output = args.run / "analysis"
    output.mkdir(exist_ok=True)
    write_csv(output / "hourly.csv", rows)
    with (output / "slow.csv").open("w", encoding="utf-8-sig", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=["completed_at", "device_id", "task_id", "duration_ms", "result"],
                                lineterminator="\n")
        writer.writeheader()
        writer.writerows(slow)
    if args.database:
        table, hours = growth(start, end, state["stored"])
        write_csv(output / "table.csv", [table])
        write_csv(output / "growth.csv", hours)
    print(f"已统计 {len(times)} 次，P99 为 {percentile(times, 0.99) / 1000} ms，"
          f"耗时至少一秒 {len(slow)} 次，连接校验告警 {sum(warnings)} 次。结果见 {output}")


if __name__ == "__main__":
    main()
