"""长跑资源、秒级慢任务和连接补测的离线验证。"""

import unittest
from datetime import datetime, timedelta
from types import SimpleNamespace

from week07_analysis import hourly_stats, metrics, percentile
from week07_probe import task_stats
from week07_report import Polls
from week07_soak import tcp_counts


class AnalysisTest(unittest.TestCase):
    start = datetime(2026, 12, 27, 23)

    def test_slow_boundaries_include_success_exclude_end(self):
        logs = [
            "2026-12-27T22:59:59 : 采集指标,POLL,1,1,0,7000000,GOOD",
            "2026-12-27T23:00:00 : 采集指标,POLL,1,1,0,1000000,GOOD",
            "2026-12-27T23:59:59 : 采集指标,POLL,2,2,0,999999,GOOD",
            "2026-12-28T00:00:00 : 采集指标,POLL,2,2,0,5000000,TIMEOUT",
            "2026-12-28T00:00:01 WARN Failed to validate connection",
            "2026-12-28T01:00:00 : 采集指标,POLL,3,3,0,1000000,GOOD",
        ]
        groups, warnings, slow = metrics(logs, self.start, 2)
        self.assertEqual([0, 1], warnings)
        self.assertEqual([2, 1], [g.results.total() for g in groups])
        self.assertEqual(["GOOD", "TIMEOUT"], [s["result"] for s in slow])
        self.assertEqual(99, percentile(list(range(100, 0, -1)), .99))

    def test_minute_boundaries_and_missing_tcp(self):
        resources = [dict(elapsed_seconds=i * 60, java_threads=70 if i <= 60 else 75, java_rss_mib=372)
                     for i in range(1, 121)]
        resources[60]["mysql_tcp"] = "0"
        resources[61]["mysql_tcp"] = ""
        groups = [Polls(), Polls()]
        first, second = hourly_stats(resources, groups, [0, 0], self.start)
        self.assertEqual(70, first["java_threads_max"])
        self.assertEqual(75, second["java_threads_min"])
        self.assertIsNone(first["mysql_tcp_max"])
        self.assertEqual(1, second["mysql_tcp_samples"])
        self.assertEqual(0, second["mysql_tcp_min"])
        resources[15]["elapsed_seconds"] = resources[14]["elapsed_seconds"]
        with self.assertRaises(ValueError):
            hourly_stats(resources, groups, [0, 0], self.start)

    def test_only_established_outbound_connections(self):
        def conn(port, status="ESTABLISHED", local=44444, ip="127.0.0.1"):
            return SimpleNamespace(status=status, raddr=SimpleNamespace(port=port, ip=ip),
                                   laddr=SimpleNamespace(port=local))
        connections = [conn(15701), conn(15720), conn(15721), conn(15705, ip="192.168.1.1"),
                       conn(6379), conn(6379, local=18707), conn(3306, "TIME_WAIT"), conn(54321)]
        self.assertEqual(dict(mysql_tcp=1, redis_tcp=1, meter_tcp=2), tcp_counts(connections, 54321))

    def test_merged_is_not_an_execution(self):
        lines = ["2026-12-27T23:00:00 : 采集触发,77001,77001,5000,1000,0,1001,0,PENDING",
                 "2026-12-27T23:00:05 : 采集触发,77001,77001,5000,6000,0,6000,1,MERGED",
                 "2026-12-27T23:00:06 : 采集执行,77001,77001,5000,1000,0,6750,2000,COMPLETED"]
        row = task_stats(lines, self.start, self.start + timedelta(minutes=1))[0]
        self.assertEqual(dict(device_id=77001, triggers=2, merged=1, executions=1,
                              max_wait_ms=5750, max_execution_ms=2), row)


if __name__ == "__main__":
    unittest.main()
