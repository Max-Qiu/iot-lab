"""在临时回环端口核对第 7 周电表的三类读请求、地址边界和只读限制。"""

import asyncio
import math
import struct
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from pymodbus.client import AsyncModbusTcpClient
from pymodbus.constants import ExcCodes
from pymodbus.server import ModbusTcpServer

from week07_demo import HOST, Meter, meter_device, set_fault, watch_faults


class MeterTest(unittest.IsolatedAsyncioTestCase):
    async def connect_meter(self, number):
        server = ModbusTcpServer(context=[meter_device(number)], address=(HOST, 0))
        await server.serve_forever(background=True)
        self.addAsyncCleanup(server.shutdown)
        port = server.transport.sockets[0].getsockname()[1]
        client = AsyncModbusTcpClient(HOST, port=port, retries=0, timeout=2)
        self.addCleanup(client.close)
        self.assertTrue(await client.connect())
        return client

    @patch("week07_demo.time")
    async def test_first_and_last_meter(self, clock):
        clock.monotonic.return_value = 100
        for number, states in ((1, [True, True, False, False]), (20, [True, False, True, True])):
            client = await self.connect_meter(number)
            coils = await client.read_coils(0, count=4)
            self.assertEqual(states, coils.bits[:4])
            holding = await client.read_holding_registers(0, count=8)
            self.assertEqual([5000, 950], holding.registers[6:])
            inputs = await client.read_input_registers(0, count=13)
            raw = struct.pack(">13H", *inputs.registers)
            a, b, c, total, energy, *temperatures = struct.unpack(">4fI3h", raw)
            self.assertAlmostEqual(a + b + c, total, delta=0.001)
            self.assertEqual(number * 100_000, energy)
            for i, power in enumerate((a, b, c)):
                volts = holding.registers[i] / 10
                amps = holding.registers[i + 3] / 100
                self.assertAlmostEqual(volts * amps * 0.95, power, delta=0.001)
                self.assertEqual(220 + holding.registers[i + 3] // 5, temperatures[i])
            clock.monotonic.return_value += 5
            later = await client.read_input_registers(8, count=2)
            self.assertGreater((later.registers[0] << 16) + later.registers[1], energy)

    async def test_invalid_addresses_and_writes(self):
        client = await self.connect_meter(1)
        for read, address in ((client.read_coils, 4), (client.read_holding_registers, 8),
                              (client.read_input_registers, 13)):
            result = await read(address, count=1)
            self.assertEqual(ExcCodes.ILLEGAL_ADDRESS, result.exception_code)
        self.assertTrue((await client.write_coil(0, False)).isError())
        self.assertTrue((await client.write_register(0, 0)).isError())
        self.assertTrue((await client.write_registers(0, [0, 0])).isError())
        self.assertTrue((await client.read_coils(0, count=1)).bits[0])
        self.assertGreater((await client.read_holding_registers(0, count=1)).registers[0], 0)


class FaultTest(unittest.IsolatedAsyncioTestCase):
    async def start_meter(self, number):
        meter = Meter(number, 0)
        await meter.switch("normal")
        self.addAsyncCleanup(meter.close)
        meter.port = meter.server.transport.sockets[0].getsockname()[1]
        return meter

    async def connect(self, meter):
        client = AsyncModbusTcpClient(HOST, port=meter.port, timeout=2, retries=0, reconnect_delay=0)
        self.addCleanup(client.close)
        self.assertTrue(await client.connect())
        return client

    async def test_switch_target_and_reopen_same_port(self):
        a = await self.start_meter(1)
        b = await self.start_meter(2)
        first = await self.connect(a)
        other = await self.connect(b)
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "fault.txt"
            watcher = asyncio.create_task(watch_faults({1: a, 2: b}, path))
            try:
                set_fault(path, "1 offline")
                await asyncio.sleep(0.25)
                self.assertFalse(first.connected)
                with self.assertRaises(OSError):
                    await asyncio.open_connection(HOST, a.port)
                self.assertFalse((await other.read_holding_registers(0)).isError())
                for command in ("0 delay", "21 dirty", "1 unknown", "2", "3 delay 4"):
                    with self.assertRaises(ValueError):
                        set_fault(path, command)
                self.assertEqual("1 offline", path.read_text(encoding="utf-8"))
                set_fault(path, "2 exception")
                await asyncio.sleep(0.25)
                restored = await self.connect(a)
                self.assertFalse((await restored.read_holding_registers(0)).isError())
                self.assertEqual(ExcCodes.ILLEGAL_ADDRESS, (await other.read_holding_registers(0)).exception_code)
                self.assertFalse((await other.read_input_registers(0)).isError())
                set_fault(path, "normal")
                await asyncio.sleep(0.25)
                self.assertFalse((await other.read_holding_registers(0)).isError())
            finally:
                watcher.cancel()
                await asyncio.gather(watcher, return_exceptions=True)

    async def test_nan_only_affects_first_float(self):
        meter = await self.start_meter(3)
        client = await self.connect(meter)
        await meter.switch("dirty")
        result = await client.read_input_registers(0, count=13)
        self.assertEqual([0x7FC0, 0], result.registers[:2])
        rest = struct.unpack(">3fI3h", struct.pack(">11H", *result.registers[2:]))
        self.assertTrue(all(math.isfinite(v) and v > 0 for v in rest))
        await meter.switch("normal")
        result = await client.read_input_registers(0, count=2)
        self.assertTrue(math.isfinite(struct.unpack(">f", struct.pack(">2H", *result.registers))[0]))

    async def test_delay_does_not_block_other_meter_and_timeout_alternates(self):
        meter = await self.start_meter(3)
        other = await self.connect(await self.start_meter(4))
        client = await self.connect(meter)
        await meter.switch("delay")
        pending = asyncio.create_task(client.read_holding_registers(0))
        await asyncio.sleep(0.05)
        self.assertFalse((await other.read_holding_registers(0)).isError())
        self.assertFalse(pending.done())
        self.assertFalse((await pending).isError())
        await meter.switch("timeout")
        with patch("week07_demo.asyncio.sleep") as delay:
            for index in range(1, 5):
                await meter.before_fc03()
                self.assertEqual(index // 2, delay.await_count)
            delay.assert_awaited_with(1.5)
            await meter.switch("normal")
            await meter.switch("timeout")
            await meter.before_fc03()
            self.assertEqual(2, delay.await_count)


if __name__ == "__main__":
    unittest.main()
