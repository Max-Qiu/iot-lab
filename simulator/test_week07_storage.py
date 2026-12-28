"""存储连接隔离、丢样基线与补写口径的离线回归，不连接共享服务。"""

import asyncio
import unittest
from contextlib import AsyncExitStack

from week07_storage import DEVICES, HOST, POINTS, StorageLink, check_phase


async def echo(reader, writer):
    try:
        while data := await reader.read(1024):
            writer.write(data)
            await writer.drain()
    finally:
        writer.close()


class StorageLinkTest(unittest.IsolatedAsyncioTestCase):
    async def test_disconnect_only_closes_test_connections_and_allows_recovery(self):
        async with AsyncExitStack() as stack:
            service = await stack.enter_async_context(await asyncio.start_server(echo, HOST, 0))
            port = service.sockets[0].getsockname()[1]
            link = StorageLink(HOST, port)
            local = await link.listen(stack)

            async def connect(target):
                reader, writer = await asyncio.open_connection(HOST, target)
                stack.callback(writer.close)
                return reader, writer

            async def check(pair):
                reader, writer = pair
                writer.write(b"ok")
                await writer.drain()
                self.assertEqual(b"ok", await asyncio.wait_for(reader.readexactly(2), 2))

            independent = await connect(port)
            original = await connect(local)
            await check(original)
            link.disconnect()
            for reader, _ in (original, await connect(local)):
                self.assertEqual(b"", await asyncio.wait_for(reader.read(1), 2))
            await check(independent)
            link.blocked = False
            await check(await connect(local))


class StorageReportTest(unittest.TestCase):
    devices = [{"device_id": device, "poll_count": 2} for device in DEVICES]
    samples = [(f"{index}-{point}", point // 100, point) for index in range(2) for point in POINTS]

    def test_missing_and_never_collected_are_different(self):
        row = dict(phase="mysql", polls=40, successes=0, generated=0, stored=0, dropped=0,
                   redis_advanced=0, latest_http=503, failures="ERROR=40", worker_rejected=0)
        check_phase(row, 2, self.devices, [])
        with self.assertRaisesRegex(RuntimeError, "dropped"):
            check_phase(dict(row, dropped=800), 2, self.devices, [])
        row.update(phase="history", successes=40, generated=800, dropped=800, redis_advanced=400, backfilled=0,
                   latest_http=200, failures="")
        check_phase(row, 2, self.devices, self.samples, no_retry=True)
        with self.assertRaisesRegex(RuntimeError, "stored"):
            check_phase(row, 2, self.devices, self.samples)
        row.update(stored=800, dropped=0, backfilled=800)
        check_phase(row, 2, self.devices, self.samples)
        with self.assertRaisesRegex(RuntimeError, "backfilled"):
            check_phase(dict(row, backfilled=799), 2, self.devices, self.samples)
        with self.assertRaisesRegex(RuntimeError, "点位"):
            check_phase(row, 2, self.devices, self.samples[1:] + [self.samples[-1]])

    def test_redis_failure_keeps_history_and_recovery_requires_all_points(self):
        row = dict(phase="redis", polls=40, successes=40, generated=800, stored=800, dropped=0,
                   redis_advanced=0, latest_http=503, failures="", worker_rejected=0,
                   redis_failed=120, redis_skipped=680)
        check_phase(row, 2, self.devices, self.samples)
        with self.assertRaisesRegex(RuntimeError, "降级"):
            check_phase(dict(row, redis_failed=800, redis_skipped=0), 2, self.devices, self.samples)
        with self.assertRaisesRegex(RuntimeError, "降级"):
            check_phase(dict(row, redis_skipped=679), 2, self.devices, self.samples)
        with self.assertRaisesRegex(RuntimeError, "redis_advanced"):
            check_phase(dict(row, phase="redis_recovered", latest_http=200, redis_advanced=399),
                        2, self.devices, self.samples)


if __name__ == "__main__":
    unittest.main()
