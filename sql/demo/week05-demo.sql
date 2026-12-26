-- 第 5 周演示专用空库。先按 README 建立 4 张表，不要在日常开发库中执行。
USE iot_lab_week05;
START TRANSACTION;

INSERT INTO iot_device (id, device_code, device_name, device_type, host, port, unit_id)
VALUES (55001, 'DEMO_01', '1 号电表', 'METER', '127.0.0.1', 15501, 1),
       (55002, 'DEMO_02', '2 号电表', 'METER', '127.0.0.1', 15502, 1),
       (55003, 'DEMO_03', '3 号电表', 'METER', '127.0.0.1', 15503, 1),
       (55004, 'DEMO_04', '4 号电表', 'METER', '127.0.0.1', 15504, 1),
       (55005, 'DEMO_05', '5 号电表', 'METER', '127.0.0.1', 15505, 1);

INSERT INTO iot_collect_task (id, device_id, task_name, interval_ms, timeout_ms, retry_count)
SELECT id, id, CONCAT(device_name, '采集'), 1000, 500, 0
FROM iot_device WHERE id BETWEEN 55001 AND 55005;

INSERT INTO iot_point (id, device_id, collect_task_id, point_code, point_name, function_code,
                       register_address, data_type, byte_order, scale_factor, value_offset, unit)
SELECT id * 10 + 1, id, id, 'VOLTAGE', '电压', 3, 0, 'UINT16', 'ABCD', 0.1, 0, 'V'
FROM iot_device WHERE id BETWEEN 55001 AND 55005
UNION ALL
SELECT id * 10 + 2, id, id, 'CURRENT', '电流', 3, 1, 'UINT16', 'ABCD', 0.01, 0, 'A'
FROM iot_device WHERE id BETWEEN 55001 AND 55005;

COMMIT;
