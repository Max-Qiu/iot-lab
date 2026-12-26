-- 开发环境配置快照，仅在空表中执行。保留原始编号，运行状态使用默认值。
USE iot_lab;

-- iot_device 共 5 条配置
INSERT INTO iot_device (`id`,`device_code`,`device_name`,`device_type`,`host`,`port`,`unit_id`,`enabled`) VALUES
    (1, 'METER_01', '1 号电表', 'METER', '127.0.0.1', 15501, 1, 1),
    (2, 'METER_02', '2 号电表', 'METER', '127.0.0.1', 15502, 1, 1),
    (3, 'METER_03', '3 号电表', 'METER', '127.0.0.1', 15503, 1, 1),
    (4, 'METER_04', '4 号电表', 'METER', '127.0.0.1', 15504, 1, 1),
    (5, 'METER_05', '5 号电表', 'METER', '127.0.0.1', 15505, 1, 1);

-- iot_collect_task 共 5 条配置
INSERT INTO iot_collect_task (`id`,`device_id`,`task_name`,`interval_ms`,`timeout_ms`,`retry_count`,`enabled`) VALUES
    (10, 1, '电表快速采集', 1000, 500, 0, 1),
    (20, 2, '2 号电表采集', 1000, 500, 0, 1),
    (30, 3, '3 号电表采集', 1000, 500, 0, 1),
    (40, 4, '4 号电表采集', 1000, 500, 0, 1),
    (50, 5, '5 号电表采集', 1000, 500, 0, 1);

-- iot_point 共 10 条配置
INSERT INTO iot_point (`id`,`device_id`,`collect_task_id`,`point_code`,`point_name`,`function_code`,`register_address`,`data_type`,`byte_order`,`scale_factor`,`value_offset`,`unit`,`enabled`,`writable`) VALUES
    (101, 1, 10, 'VOLTAGE', '电压', 3, 0, 'UINT16', 'ABCD', 0.100000000000, 0.000000000000, 'V', 1, 0),
    (102, 1, 10, 'CURRENT', '电流', 3, 1, 'UINT16', 'ABCD', 0.010000000000, 0.000000000000, 'A', 1, 0),
    (201, 2, 20, 'VOLTAGE', '电压', 3, 0, 'UINT16', 'ABCD', 0.100000000000, 0.000000000000, 'V', 1, 0),
    (202, 2, 20, 'CURRENT', '电流', 3, 1, 'UINT16', 'ABCD', 0.010000000000, 0.000000000000, 'A', 1, 0),
    (301, 3, 30, 'VOLTAGE', '电压', 3, 0, 'UINT16', 'ABCD', 0.100000000000, 0.000000000000, 'V', 1, 0),
    (302, 3, 30, 'CURRENT', '电流', 3, 1, 'UINT16', 'ABCD', 0.010000000000, 0.000000000000, 'A', 1, 0),
    (401, 4, 40, 'VOLTAGE', '电压', 3, 0, 'UINT16', 'ABCD', 0.100000000000, 0.000000000000, 'V', 1, 0),
    (402, 4, 40, 'CURRENT', '电流', 3, 1, 'UINT16', 'ABCD', 0.010000000000, 0.000000000000, 'A', 1, 0),
    (501, 5, 50, 'VOLTAGE', '电压', 3, 0, 'UINT16', 'ABCD', 0.100000000000, 0.000000000000, 'V', 1, 0),
    (502, 5, 50, 'CURRENT', '电流', 3, 1, 'UINT16', 'ABCD', 0.010000000000, 0.000000000000, 'A', 1, 0);

-- iot_alarm_rule 共 0 条配置
