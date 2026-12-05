"""IoT-Lab 第 1 周的电表模拟器，供 Java Socket Demo 使用 FC03 读取。"""

import logging

from pymodbus.server import StartTcpServer
from pymodbus.simulator import DataType, SimData, SimDevice


def main():
    """配置模拟设备的寄存器，并启动 Modbus TCP 服务。"""
    # 开启 INFO 级别日志，便于在终端确认服务已经开始监听。
    logging.basicConfig(level=logging.INFO)

    # 从零基地址 0 开始，列表中的每个原始值依次占用一个 16 位寄存器。
    # Java 客户端按点位比例将地址 0 的 2205 换算为 220.5 V，将地址 1 的 523 换算为 5.23 A。
    registers = SimData(
        address=0,
        values=[2205, 523],
        datatype=DataType.REGISTERS,
        readonly=True,  # 将这两个寄存器设为只读，避免联调期间改动初始值。
    )

    # id 对应 Modbus TCP 报头中的 Unit ID。Java 请求也使用 1，报文字节为 01。
    device = SimDevice(id=1, simdata=registers)

    # 127.0.0.1 是回环地址，服务只接收本机连接。调用会持续监听，按 Ctrl+C 退出。
    StartTcpServer(device, address=("127.0.0.1", 1502))


# 直接运行 server.py 时，Python 会把 __name__ 设为 "__main__"，从这里启动服务。
if __name__ == "__main__":
    main()
