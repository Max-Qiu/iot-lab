-- 第 6 周温控器演示专用空库。先按 README 复制表结构，固定编号仅插入一次。
USE iot_lab_week06;
START TRANSACTION;

INSERT INTO iot_device (id, device_code, device_name, device_type, host, port, unit_id)
VALUES (66001, 'TEMP_SIM_01', '模拟温控器', 'TEMPERATURE', '127.0.0.1', 15601, 1);

INSERT INTO iot_collect_task (id, device_id, task_name, interval_ms, timeout_ms, retry_count)
VALUES (66001, 66001, '温控器采集', 1000, 1000, 0);

-- 点位保留 FC03 读取配置。仅设定值可写，写功能码不存入读取功能码列。
INSERT INTO iot_point (id, device_id, collect_task_id, point_code, point_name, function_code,
                       register_address, data_type, byte_order, scale_factor, value_offset, unit, writable)
VALUES (660011, 66001, 66001, 'TEMPERATURE', '实测温度', 3, 0, 'UINT16', 'ABCD', 0.1, 0, '℃', 0),
       (660012, 66001, 66001, 'SETPOINT', '温度设定值', 3, 1, 'UINT16', 'ABCD', 0.1, 0, '℃', 1);

INSERT INTO iot_alarm_rule (id, point_id, rule_name, `operator`, threshold_value, recovery_value, severity)
VALUES (66001, 660011, '实测温度过高', '>', 80, 75, 'WARNING');

COMMIT;
