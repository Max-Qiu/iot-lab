"""第 6 周本机温控器。FC03 读取温度和设定值，仅 FC06 可修改设定值。"""

import asyncio
import time
from datetime import datetime, timedelta, timezone

from pymodbus.constants import ExcCodes
from pymodbus.server import ModbusTcpServer
from pymodbus.simulator import DataType, SimData, SimDevice


HOST = "127.0.0.1"
PORT = 15601
UNIT_ID = 1
TEMPERATURE = 0
SETPOINT = 1
# 两个寄存器都用 UINT16 表示 0.1 ℃，设定值范围为 10.0 至 90.0 ℃。
INITIAL_RAW = 250
MIN_RAW = 100
MAX_RAW = 900
RATE_RAW_PER_SECOND = 100


def log(message):
    now = datetime.now(timezone(timedelta(hours=8))).isoformat(timespec="milliseconds")
    print(f"{now} {message}", flush=True)


def temperature_device():
    temperature = float(INITIAL_RAW)
    last_update = time.monotonic()

    async def update(function_code, start_address, address, count, registers, set_values):
        nonlocal temperature, last_update
        if function_code not in (3, 6):
            return ExcCodes.ILLEGAL_FUNCTION
        if function_code == 6:
            if address != SETPOINT or count != 1:
                return ExcCodes.ILLEGAL_ADDRESS
            # PyModbus 在 FC06 写入后还会调用一次只读回调来生成回显。
            if set_values is not None and not MIN_RAW <= set_values[0] <= MAX_RAW:
                return ExcCodes.ILLEGAL_VALUE

        # 写入前先按旧设定值推进到当前时刻，保留小数余量，避免轮询频率改变升降温速度。
        now = time.monotonic()
        step = (now - last_update) * RATE_RAW_PER_SECOND
        last_update = now
        difference = registers[SETPOINT - start_address] - temperature
        temperature += max(-step, min(step, difference))
        registers[TEMPERATURE - start_address] = round(temperature)
        if set_values is not None:
            log(f"FC06 设定温度 {set_values[0] / 10:.1f} ℃，当前温度 {temperature / 10:.1f} ℃")
        return None

    registers = [
        SimData(address=TEMPERATURE, values=[INITIAL_RAW], datatype=DataType.REGISTERS, readonly=True),
        SimData(address=SETPOINT, values=[INITIAL_RAW], datatype=DataType.REGISTERS, readonly=False),
    ]
    return SimDevice(id=UNIT_ID, simdata=registers, action=update)


async def main():
    server = ModbusTcpServer(context=[temperature_device()], address=(HOST, PORT))
    try:
        await server.serve_forever(background=True)
        log(f"模拟温控器已启动，地址 {HOST}:{PORT}，Unit ID {UNIT_ID}，初始温度 {INITIAL_RAW / 10:.1f} ℃")
        await asyncio.Event().wait()
    finally:
        await server.shutdown()


if __name__ == "__main__":
    try:
        asyncio.run(main())
    except KeyboardInterrupt:
        pass
