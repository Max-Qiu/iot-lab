"""第 5 周五台只读电表。创建故障标记可让 3 号电表临时下线。"""

import argparse
import asyncio
import math
import time
from collections import Counter
from datetime import datetime, timedelta, timezone
from pathlib import Path

from pymodbus.server import ModbusTcpServer
from pymodbus.simulator import DataType, SimData, SimDevice


def log(message):
    now = datetime.now(timezone(timedelta(hours=8))).isoformat(timespec="milliseconds")
    print(f"{now} {message}", flush=True)


async def start_meter(number, counters):
    port = 15500 + number

    async def update(function_code, start_address, address, count, registers, set_values):
        # 仅在读取前生成当前时刻的值。每台电表的负载、相位不同，重连后沿同一时间轴继续。
        phase = time.monotonic() / 6 + number
        registers[0] = 2180 + number * 7 + round(18 * math.sin(phase) + 4 * math.cos(phase * 3))
        registers[1] = 230 + number * 95 + round(43 * math.cos(phase * 0.8))

    def trace(sending, pdu):
        if not sending:
            counters[number, pdu.function_code] += 1
        return pdu

    registers = SimData(address=0, values=[2200, 500], datatype=DataType.REGISTERS, readonly=True)
    device = SimDevice(id=1, simdata=registers, action=update)
    server = ModbusTcpServer(context=[device], address=("127.0.0.1", port), trace_pdu=trace)
    await server.serve_forever(background=True)
    log(f"{number} 号电表已上线，端口 {port}")
    return server


async def main(offline_file):
    servers = {}
    counters = Counter()
    next_report = time.monotonic() + 5
    try:
        for number in range(1, 6):
            servers[number] = await start_meter(number, counters)
        while True:
            if offline_file.exists():
                if 3 in servers:
                    await servers.pop(3).shutdown()
                    log("3 号电表已下线")
            elif 3 not in servers:
                servers[3] = await start_meter(3, counters)
            await asyncio.sleep(0.25)
            if time.monotonic() >= next_report:
                reads = [counters[i, 3] for i in range(1, 6)]
                others = sum(counters.values()) - sum(reads)
                log(f"1 至 5 号电表累计 FC03 请求 {reads}，其他功能码 {others}")
                next_report = time.monotonic() + 5
    finally:
        for server in servers.values():
            await server.shutdown()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    offline_file = Path(__file__).resolve().parents[1] / "backend" / "iot-server" / "target" / "meter3.offline"
    parser.add_argument("--offline-file", type=Path, default=offline_file,
                        help="该文件存在时停止 3 号电表，移除后恢复")
    args = parser.parse_args()
    try:
        asyncio.run(main(args.offline_file))
    except KeyboardInterrupt:
        pass
