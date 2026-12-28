"""第 7 周长跑计时、日志增量读取和隔离判定的离线测试。"""

import io
import unittest

from week07_report import MARKER
from week07_soak import DAY, fault_stats, plan, read_interval


class SoakTest(unittest.TestCase):
    def test_day_plan_keeps_both_faults_inside_window(self):
        self.assertEqual(86400, DAY)
        self.assertEqual([(21600, "3 offline"), (21630, "normal"),
                          (64800, "3 timeout"), (64830, "normal")], plan(False))
        self.assertLess(plan(True)[-1][0], 60)

    def test_partial_line_is_counted_once(self):
        first = f"{MARKER}POLL,77003,77003,0,1,TIMEOUT\n{MARKER}HISTORY,20,2\n"
        last = f"{MARKER}POLL,77003,77003,0,1,GOOD"
        stream = io.BytesIO((first + last).encode())
        self.assertEqual(dict(polls=1, failures=1, queue_peak=20, dropped=2, online=None), read_interval(stream))
        offset = stream.tell()
        stream.seek(0, 2)
        stream.write(b"\n")
        stream.seek(offset)
        self.assertEqual(1, read_interval(stream)["polls"])
        self.assertEqual(0, read_interval(stream)["polls"])

    def test_recovery_requires_new_good_read_and_other_device_failures_are_separate(self):
        events = [f"2026-12-27 12:00:{s}.000 3 号电表切换为 {mode}\n"
                  for s, mode in [(10, "offline"), (20, "normal"), (30, "timeout"), (40, "normal")]]
        logs = [f"2026-12-27T12:00:{s}.000{MARKER}POLL,{d},{d},0,1,{result}\n" for s, d, result in [
            (10, 77003, "CONNECTION"), (12, 77002, "TIMEOUT"), (15, 77001, "GOOD"), (16, 77001, "GOOD"),
            (21, 77003, "GOOD"), (31, 77003, "TIMEOUT"), (42, 77001, "GOOD")]]
        offline, timeout = fault_stats(logs, events)
        self.assertEqual(1, offline["observed"])
        self.assertEqual(1, offline["other_failures"])
        self.assertEqual(1, offline["healthy_devices"])
        self.assertEqual(1000, offline["recovery_ms"])
        self.assertEqual(1, timeout["observed"])
        self.assertIsNone(timeout["recovery_ms"])
        with self.assertRaisesRegex(RuntimeError, "完整"):
            fault_stats(logs, events[:-1])


if __name__ == "__main__":
    unittest.main()
