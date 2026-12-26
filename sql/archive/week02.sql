-- 第 2 周：设备、采集任务和点位。示例使用固定 ID，在空表中执行一次。
CREATE DATABASE IF NOT EXISTS iot_lab DEFAULT CHARACTER SET utf8mb4;
USE iot_lab;

-- 1. 设备表：连接哪台设备
CREATE TABLE IF NOT EXISTS iot_device (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '设备主键',
    device_code  VARCHAR(64)  COMMENT '设备编码',
    device_name  VARCHAR(100) COMMENT '设备名称',
    device_type  VARCHAR(32)  COMMENT '设备类别',
    host         VARCHAR(255) COMMENT 'Modbus TCP 主机名或 IP 地址',
    port         INT DEFAULT 502 COMMENT 'Modbus TCP 端口',
    unit_id      INT COMMENT 'Modbus 单元标识',
    enabled      TINYINT DEFAULT 1 COMMENT '是否启用，1 是，0 否',
    status       VARCHAR(16) DEFAULT 'UNKNOWN' COMMENT '通信状态，UNKNOWN、ONLINE、OFFLINE',
    last_seen_at DATETIME(3) COMMENT '最近收到有效响应的时间，UTC',
    INDEX idx_device_code (device_code)
) COMMENT = '设备表';

-- 2. 采集任务表：多久采集一次
CREATE TABLE IF NOT EXISTS iot_collect_task (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '任务主键',
    device_id   BIGINT COMMENT '所属设备 ID',
    task_name   VARCHAR(100) COMMENT '任务名称',
    interval_ms INT COMMENT '采集周期，毫秒',
    timeout_ms  INT DEFAULT 2000 COMMENT '单次请求超时时间，毫秒',
    retry_count INT DEFAULT 0 COMMENT '失败后的额外重试次数',
    enabled     TINYINT DEFAULT 1 COMMENT '是否启用，1 是，0 否',
    INDEX idx_task_device (device_id)
) COMMENT = '采集任务表';

-- 3. 点位表：读取哪个地址，如何解码
CREATE TABLE IF NOT EXISTS iot_point (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '点位主键',
    device_id        BIGINT COMMENT '所属设备 ID',
    collect_task_id  BIGINT COMMENT '采集任务 ID，留空表示仅手动试读',
    point_code       VARCHAR(64)  COMMENT '点位编码',
    point_name       VARCHAR(100) COMMENT '点位名称',
    function_code    INT COMMENT '读取功能码，例如 3 表示 FC03',
    register_address INT COMMENT '零基起始地址',
    data_type        VARCHAR(16) COMMENT '数据类型',
    byte_order       CHAR(4) COMMENT '字节顺序，BOOL 留空',
    scale_factor     DECIMAL(24, 12) COMMENT '比例，BOOL 留空',
    value_offset     DECIMAL(24, 12) COMMENT '偏移量，BOOL 留空',
    unit             VARCHAR(32) COMMENT '工程单位',
    enabled          TINYINT DEFAULT 1 COMMENT '是否启用，1 是，0 否',
    writable         TINYINT DEFAULT 0 COMMENT '是否允许写入，1 是，0 否',
    INDEX idx_point_device_code (device_id, point_code),
    INDEX idx_point_device_task_enabled (device_id, collect_task_id, enabled)
) COMMENT = '设备点位表';

-- 4. 示例数据：1 号电表的电压和电流共用任务 10，每秒采集一次。
INSERT INTO iot_device (id, device_code, device_name, device_type, host, port, unit_id)
VALUES (1, 'METER_01', '1 号电表', 'METER', '127.0.0.1', 1502, 1);

INSERT INTO iot_collect_task (id, device_id, task_name, interval_ms, timeout_ms, retry_count)
VALUES (10, 1, '电表快速采集', 1000, 2000, 1);

INSERT INTO iot_point (id, device_id, collect_task_id, point_code, point_name, function_code,
                       register_address, data_type, byte_order, scale_factor, value_offset, unit)
VALUES (101, 1, 10, 'VOLTAGE', '电压', 3, 0, 'UINT16', 'ABCD', 0.1, 0, 'V'),
       (102, 1, 10, 'CURRENT', '电流', 3, 1, 'UINT16', 'ABCD', 0.01, 0, 'A');
