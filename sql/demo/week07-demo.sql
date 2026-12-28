-- 第 7 周独立演示库。只复制当前开发库表结构，不复制数据，不重置已有配置或历史。
SET time_zone = '+08:00';
CREATE DATABASE IF NOT EXISTS iot_lab_week07 CHARACTER SET utf8mb4;
CREATE TABLE IF NOT EXISTS iot_lab_week07.iot_device LIKE iot_lab.iot_device;
CREATE TABLE IF NOT EXISTS iot_lab_week07.iot_collect_task LIKE iot_lab.iot_collect_task;
CREATE TABLE IF NOT EXISTS iot_lab_week07.iot_point LIKE iot_lab.iot_point;
CREATE TABLE IF NOT EXISTS iot_lab_week07.iot_point_history LIKE iot_lab.iot_point_history;
CREATE TABLE IF NOT EXISTS iot_lab_week07.iot_alarm_rule LIKE iot_lab.iot_alarm_rule;
CREATE TABLE IF NOT EXISTS iot_lab_week07.iot_alarm_event LIKE iot_lab.iot_alarm_event;
CREATE TABLE IF NOT EXISTS iot_lab_week07.iot_device_command LIKE iot_lab.iot_device_command;

START TRANSACTION;

-- 固定编号便于跨轮次对账。重复执行只补充缺失的主键。
INSERT INTO iot_lab_week07.iot_device (id, device_code, device_name, device_type, host, port, unit_id)
WITH RECURSIVE meters(n) AS (
    SELECT 1 UNION ALL SELECT n + 1 FROM meters WHERE n < 20
)
SELECT 77000 + n, CONCAT('W07_', LPAD(n, 2, '0')), CONCAT(n, ' 号三相电表'),
       'METER', '127.0.0.1', 15700 + n, 1
FROM meters
WHERE NOT EXISTS (SELECT 1 FROM iot_lab_week07.iot_device WHERE id = 77000 + n);

INSERT INTO iot_lab_week07.iot_collect_task (id, device_id, task_name, interval_ms, timeout_ms, retry_count)
SELECT d.id, d.id, CONCAT(d.device_name, '采集'), 5000, 1000, 0
FROM iot_lab_week07.iot_device d
WHERE d.id BETWEEN 77001 AND 77020
  AND NOT EXISTS (SELECT 1 FROM iot_lab_week07.iot_collect_task t WHERE t.id = d.id);

-- 与 simulator/week07_demo.py 对应。各功能码地址从 0 开始，32 位点占两个寄存器。
INSERT INTO iot_lab_week07.iot_point
    (id, device_id, collect_task_id, point_code, point_name, function_code,
     register_address, data_type, byte_order, scale_factor, value_offset, unit, writable)
WITH points(seq, code, label, fc, addr, dtype, factor, unit) AS (
    VALUES
        ROW( 1, 'CLOSED',        '合闸',       1,  0, 'BOOL',    NULL,  NULL),
        ROW( 2, 'REMOTE',        '远程模式',   1,  1, 'BOOL',    NULL,  NULL),
        ROW( 3, 'FAN',           '风扇运行',   1,  2, 'BOOL',    NULL,  NULL),
        ROW( 4, 'HIGH_LOAD',     '高负载',     1,  3, 'BOOL',    NULL,  NULL),
        ROW( 5, 'VOLTAGE_A',     'A 相电压',   3,  0, 'UINT16',  0.1,   'V'),
        ROW( 6, 'VOLTAGE_B',     'B 相电压',   3,  1, 'UINT16',  0.1,   'V'),
        ROW( 7, 'VOLTAGE_C',     'C 相电压',   3,  2, 'UINT16',  0.1,   'V'),
        ROW( 8, 'CURRENT_A',     'A 相电流',   3,  3, 'UINT16',  0.01,  'A'),
        ROW( 9, 'CURRENT_B',     'B 相电流',   3,  4, 'UINT16',  0.01,  'A'),
        ROW(10, 'CURRENT_C',     'C 相电流',   3,  5, 'UINT16',  0.01,  'A'),
        ROW(11, 'FREQUENCY',     '频率',       3,  6, 'UINT16',  0.01,  'Hz'),
        ROW(12, 'POWER_FACTOR',  '功率因数',   3,  7, 'UINT16',  0.001, NULL),
        ROW(13, 'POWER_A',       'A 相功率',   4,  0, 'FLOAT32', 1,     'W'),
        ROW(14, 'POWER_B',       'B 相功率',   4,  2, 'FLOAT32', 1,     'W'),
        ROW(15, 'POWER_C',       'C 相功率',   4,  4, 'FLOAT32', 1,     'W'),
        ROW(16, 'POWER_TOTAL',   '总有功功率', 4,  6, 'FLOAT32', 1,     'W'),
        ROW(17, 'ENERGY',        '累计电能',   4,  8, 'UINT32',  0.001, 'kWh'),
        ROW(18, 'TEMPERATURE_A', 'A 相温度',   4, 10, 'INT16',   0.1,   '℃'),
        ROW(19, 'TEMPERATURE_B', 'B 相温度',   4, 11, 'INT16',   0.1,   '℃'),
        ROW(20, 'TEMPERATURE_C', 'C 相温度',   4, 12, 'INT16',   0.1,   '℃')
)
SELECT d.id * 100 + p.seq, d.id, d.id, p.code, p.label, p.fc, p.addr, p.dtype,
       IF(p.fc = 1, NULL, 'ABCD'), p.factor, IF(p.fc = 1, NULL, 0), p.unit, 0
FROM iot_lab_week07.iot_device d CROSS JOIN points p
WHERE d.id BETWEEN 77001 AND 77020
  AND NOT EXISTS (SELECT 1 FROM iot_lab_week07.iot_point x WHERE x.id = d.id * 100 + p.seq);

COMMIT;
