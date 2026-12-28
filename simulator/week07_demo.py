"""第 7 周只读三相电表。每台设备独占一个回环端口，使用相同的零基地址表。"""

import argparse
import asyncio
import math
import struct
import time
from contextlib import AsyncExitStack
from datetime import datetime
from pathlib import Path
from tempfile import NamedTemporaryFile

from pymodbus.constants import ExcCodes
from pymodbus.server import ModbusTcpServer
from pymodbus.simulator import DataType, SimData, SimDevice


HOST = "127.0.0.1"
BASE_PORT = 15700
METER_COUNT = 20
FAULT_FILE = Path(__file__).resolve().parents[1] / "backend/iot-server/target/week07-fault.txt"
MODES = ("offline", "delay", "exception", "dirty", "timeout")


def parse_fault(command):
    """一次只影响一台电表。返回电表序号和模式，序号 0 表示全部恢复。"""
    if command == "normal":
        return 0, "normal"
    parts = command.split()
    if len(parts) != 2 or not parts[0].isascii() or not parts[0].isdigit() or parts[1] not in MODES:
        raise ValueError("格式为 电表序号 故障模式，或 normal")
    number = int(parts[0])
    if not 1 <= number <= METER_COUNT:
        raise ValueError(f"电表序号必须在 1 至 {METER_COUNT} 之间")
    return number, parts[1]


def set_fault(path, command):
    parse_fault(command)
    path.parent.mkdir(parents=True, exist_ok=True)
    # 在同一目录原子替换，监视器只能读到完整指令。
    with NamedTemporaryFile(dir=path.parent, mode="w", encoding="utf-8", delete=False) as stream:
        stream.write(command)
    pending = Path(stream.name)
    try:
        pending.replace(path)
    finally:
        pending.unlink(missing_ok=True)


class Meter:
    def __init__(self, number, port):
        self.number = number
        self.port = port
        self.mode = "normal"
        self.reads = 0
        self.server = None
        # 端口恢复时复用同一电表的电能状态。
        self.device = meter_device(number, self)

    async def close(self):
        if self.server is not None:
            await self.server.shutdown()
            self.server = None

    async def switch(self, mode):
        if mode == "offline":
            await self.close()
        elif self.server is None:
            server = ModbusTcpServer(context=[self.device], address=(HOST, self.port))
            await server.serve_forever(background=True)
            self.server = server
        if mode != self.mode:
            self.mode = mode
            self.reads = 0
            print(f"{datetime.now().isoformat(' ', timespec='milliseconds')} {self.number} 号电表切换为 {mode}",
                  flush=True)

    async def before_fc03(self):
        # 只延迟本请求，不阻塞其他端口。按请求计数，断开客户端连接不重置交替顺序。
        if self.mode == "exception":
            return ExcCodes.ILLEGAL_ADDRESS
        if self.mode == "delay":
            await asyncio.sleep(0.3)
        elif self.mode == "timeout":
            self.reads += 1
            if self.reads % 2 == 0:
                await asyncio.sleep(1.5)
        return None


def meter_device(number, meter=None):
    # 累计电能按实际经过时间积分，避免增加轮询次数就增加用电量。
    last_update = time.monotonic()
    energy_wh = number * 100_000

    async def update(function_code, start_address, address, count, registers, set_values):
        nonlocal last_update, energy_wh
        if function_code not in (1, 3, 4) or set_values is not None:
            return ExcCodes.ILLEGAL_FUNCTION
        if function_code == 3 and meter is not None:
            error = await meter.before_fc03()
            if error is not None:
                return error

        now = time.monotonic()
        phase = now / 10 + number
        # 电压单位 0.1 V，电流单位 0.01 A，功率因数固定为 0.95。
        volts = [2180 + number * 2 + round(12 * math.sin(phase + i)) for i in range(3)]
        amps = [200 + number * 25 + round(50 * math.cos(phase + i)) for i in range(3)]
        if function_code == 1:
            # PyModbus 将线圈按低位在前打包。只开放合闸、远程、风扇、高负载四位。
            if address >= 4:
                return ExcCodes.ILLEGAL_ADDRESS
            registers[0] = 1 | ((number % 2) << 1) | ((max(amps) > 450) << 2) | ((max(amps) > 650) << 3)
        elif function_code == 3:
            registers[:8] = volts + amps + [5000, 950]
        else:
            watts = [v * a * 0.95 / 1000 for v, a in zip(volts, amps)]
            total = sum(watts)
            energy_wh += total * (now - last_update) / 3600
            last_update = now
            temperatures = [220 + a // 5 for a in amps]
            # 4 个 FLOAT32、1 个 UINT32、3 个 INT16，均为 ABCD 大端顺序。
            raw = struct.pack(">4fI3h", *watts, total, int(energy_wh), *temperatures)
            registers[:13] = struct.unpack(">13H", raw)
            if meter is not None and meter.mode == "dirty":
                # 仅覆盖 A 相功率的响应字节，避免 NaN 进入总功率或电能积分。
                registers[:2] = [0x7FC0, 0]
        return None

    # 四个数据区相互独立。FC02 占位区不对外提供读数。
    blocks = (
        [SimData(address=0, values=[False] * 4, datatype=DataType.BITS, readonly=True)],
        [SimData(address=0, values=[False], datatype=DataType.BITS, readonly=True)],
        [SimData(address=0, values=[0] * 8, datatype=DataType.REGISTERS, readonly=True)],
        [SimData(address=0, values=[0] * 13, datatype=DataType.REGISTERS, readonly=True)],
    )
    return SimDevice(id=1, simdata=blocks, action=update)


async def watch_faults(meters, path):
    previous = "normal"
    active = 0
    while True:
        try:
            command = path.read_text(encoding="utf-8-sig").strip()
        except FileNotFoundError:
            command = "normal"
        except (OSError, UnicodeError) as error:
            print(f"读取故障开关失败，保留原状态，{error}", flush=True)
            await asyncio.sleep(1)
            continue
        if command != previous:
            try:
                number, mode = parse_fault(command)
            except ValueError as error:
                print(f"忽略无效故障指令，{error}", flush=True)
                previous = command
                continue
            try:
                if active and active != number:
                    await meters[active].switch("normal")
                if number:
                    await meters[number].switch(mode)
                active = number
            except (RuntimeError, OSError) as error:
                # 例如掉线期间端口被占用，只重试该设备，其他 19 个监听器继续服务。
                print(f"切换故障失败，稍后重试，{error}", flush=True)
                await asyncio.sleep(1)
                continue
            previous = command
        await asyncio.sleep(0.1)


async def main(fault_file):
    meters = {}
    async with AsyncExitStack() as servers:
        for number in range(1, METER_COUNT + 1):
            meter = Meter(number, BASE_PORT + number)
            await meter.switch("normal")
            servers.push_async_callback(meter.close)
            meters[number] = meter
        print(f"{datetime.now():%Y-%m-%d %H:%M:%S} 已启动 {METER_COUNT} 台只读电表，"
              f"{HOST}:{BASE_PORT + 1}–{BASE_PORT + METER_COUNT}，Unit ID 1，每台 20 个点位", flush=True)
        await watch_faults(meters, fault_file)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fault-file", type=Path, default=FAULT_FILE, help="故障开关文件，缺省或 normal 表示正常")
    controls = parser.add_mutually_exclusive_group()
    controls.add_argument("--set", nargs=2, metavar=("序号", "模式"), help="切换故障模式，可选 " + "、".join(MODES))
    controls.add_argument("--clear", action="store_true", help="恢复正常采集")
    args = parser.parse_args()
    if args.set or args.clear:
        command = "normal" if args.clear else " ".join(args.set)
        try:
            set_fault(args.fault_file, command)
        except (OSError, ValueError) as error:
            parser.error(str(error))
        print(f"已写入故障指令 {command}，请核对模拟器日志")
        raise SystemExit
    try:
        asyncio.run(main(args.fault_file))
    except KeyboardInterrupt:
        pass
