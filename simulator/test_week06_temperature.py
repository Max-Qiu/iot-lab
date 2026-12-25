"""使用独立回环端口验证模拟器，拒绝请求不得修改原设定值。"""

import unittest

from pymodbus.client import AsyncModbusTcpClient
from pymodbus.constants import ExcCodes
from pymodbus.server import ModbusTcpServer

from week06_temperature import HOST, temperature_device


class TemperatureTest(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        server = ModbusTcpServer(context=[temperature_device()], address=(HOST, 0))
        await server.serve_forever(background=True)
        self.addAsyncCleanup(server.shutdown)
        port = server.transport.sockets[0].getsockname()[1]
        self.client = AsyncModbusTcpClient(HOST, port=port, retries=0, timeout=2)
        self.addCleanup(self.client.close)
        self.assertTrue(await self.client.connect())

    async def test_boundaries_and_readback(self):
        initial = await self.client.read_holding_registers(0, count=2)
        self.assertEqual([250, 250], initial.registers)
        for value in (100, 900, 255):
            echo = await self.client.write_register(1, value)
            self.assertFalse(echo.isError())
            self.assertEqual(1, echo.address)
            self.assertEqual([value], echo.registers)
            actual = await self.client.read_holding_registers(1)
            self.assertEqual([value], actual.registers)

    async def test_only_setpoint_accepts_fc06(self):
        for address, value, expected in (
            (0, 300, ExcCodes.ILLEGAL_ADDRESS),
            (2, 300, ExcCodes.ILLEGAL_ADDRESS),
            (1, 99, ExcCodes.ILLEGAL_VALUE),
            (1, 901, ExcCodes.ILLEGAL_VALUE),
        ):
            response = await self.client.write_register(address, value)
            self.assertEqual(expected, response.exception_code)
        # 即使 FC16 只带一个值也不能用它替代 FC06。共享数据区的线圈写入也要拒绝。
        multiple = await self.client.write_registers(1, [300])
        self.assertEqual(ExcCodes.ILLEGAL_FUNCTION, multiple.exception_code)
        coil = await self.client.write_coil(1, True)
        self.assertEqual(ExcCodes.ILLEGAL_FUNCTION, coil.exception_code)
        actual = await self.client.read_holding_registers(0, count=2)
        self.assertEqual([250, 250], actual.registers)


if __name__ == "__main__":
    unittest.main()
