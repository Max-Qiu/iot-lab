"""验证第 7 周采集统计口径、窗口边界和无数据场景。"""

import csv
import gzip
import tempfile
import unittest
from datetime import datetime
from pathlib import Path

from week07_report import analyze, export, read_logs


def event(second, payload):
    return f"2026-12-27T21:30:{second:02d}.000+08:00 DEBUG 1 --- [main] iot.metrics : 采集指标,{payload}\n"


class ReportTest(unittest.TestCase):
    def test_attempts_include_retries_errors_and_partial_failure(self):
        lines = [
            event(0, "BEGIN"), event(1, "POLL,1,10,0,1000,TIMEOUT"),
            event(2, "POLL,1,10,1,2000,GOOD"), event(3, "POLL,2,20,0,3500,DECODE"),
            event(4, "POLL,2,20,0,5500,ERROR"), event(4, "WORKERS,5,1"),
            event(5, "HISTORY,30,2"), event(6, "HISTORY,0,3"),
            event(7, "ONLINE,2"), event(8, "ONLINE,0"), event(9, "ONLINE,UNKNOWN"),
        ]
        summary, devices, timeline = analyze(lines)
        self.assertEqual(0.25, summary["poll_success_rate"])
        self.assertEqual(1, summary["retry_count"])
        self.assertEqual(3, summary["poll_latency_ms"])
        self.assertEqual(5.5, summary["poll_latency_p95_ms"])
        self.assertEqual("DECODE=1 ERROR=1 TIMEOUT=1", summary["failures"])
        self.assertEqual(30, summary["queue_depth"])
        self.assertEqual(5, summary["history_dropped"])
        self.assertEqual(5, summary["worker_queue_depth"])
        self.assertEqual(1, summary["worker_rejected"])
        self.assertIsNone(summary["device_online_count"])
        self.assertEqual(0, summary["device_online_min"])
        self.assertEqual(1, summary["online_unknown_count"])
        self.assertEqual([0.5, 0.0], [row["poll_success_rate"] for row in devices])
        self.assertEqual(1, len(timeline))

    def test_latest_run_half_open_window_and_empty_bucket(self):
        lines = [
            event(0, "BEGIN"), event(5, "POLL,1,10,0,1000,ERROR"), "普通日志\n",
            event(1, "BEGIN"), event(4, "POLL,1,10,0,1000,ERROR"),
            event(5, "POLL,1,10,0,1500,GOOD"), event(25, "ONLINE,1"),
            event(26, "POLL,1,10,0,2000,ERROR"),
        ]
        summary, _, timeline = analyze(lines, datetime(2026, 12, 27, 21, 30, 5), datetime(2026, 12, 27, 21, 30, 26))
        self.assertEqual(1, summary["poll_count"])
        self.assertEqual(1.5, summary["poll_latency_ms"])
        self.assertEqual([1, 0, 0], [row["poll_count"] for row in timeline])
        self.assertIsNone(timeline[1]["poll_success_rate"])
        self.assertIsNone(timeline[1]["poll_latency_ms"])
        self.assertIsNone(timeline[1]["queue_depth"])

    def test_nearest_rank_and_csv(self):
        lines = [event(0, "BEGIN")] + [event(i, f"POLL,1,10,0,{i * 1000},GOOD") for i in range(1, 21)]
        with tempfile.TemporaryDirectory() as folder:
            output = Path(folder)
            export(output, *analyze(lines))
            self.assertEqual({"summary.csv", "devices.csv", "timeline.csv"}, {p.name for p in output.iterdir()})
            with (output / "summary.csv").open(encoding="utf-8-sig") as stream:
                row = next(csv.DictReader(stream))
                self.assertEqual("19.0", row["poll_latency_p95_ms"])
                self.assertEqual("", row["device_online_count"])

    def test_rotated_files_and_shutdown_without_queue_depth(self):
        with tempfile.TemporaryDirectory() as folder:
            archive = Path(folder) / "first.log.gz"
            current = Path(folder) / "current.log"
            with gzip.open(archive, "wt", encoding="utf-8") as stream:
                stream.write(event(0, "BEGIN") + event(1, "POLL,1,10,0,1000,GOOD"))
            current.write_text(event(12, "HISTORY,,4"), encoding="utf-8")
            summary, _, timeline = analyze(read_logs([archive, current]), end=datetime(2026, 12, 27, 21, 30, 30))
            self.assertEqual(1, summary["poll_count"])
            self.assertEqual(4, summary["history_dropped"])
            self.assertIsNone(summary["queue_depth"])
            self.assertEqual(3, len(timeline))

    def test_missing_or_malformed_log_is_not_a_success(self):
        for lines in ([], [event(0, "BEGIN")], [event(0, "BEGIN"), event(1, "POLL,1,2")]):
            with self.assertRaises(ValueError):
                analyze(lines)


if __name__ == "__main__":
    unittest.main()
