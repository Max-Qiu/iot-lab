-- 第 6 周独立演示库对账。仅查询，使用新建演示库时每组结果只包含本次验收。
USE iot_lab_week06;

-- 每个请求标识只有一行，拒绝也有明确的原因和完成时间。
SELECT request_id, device_id, point_id, CAST(target_value AS DECIMAL(6, 2)) AS target_value,
       requested_by, requested_at, status, response, completed_at
FROM iot_device_command
ORDER BY id;

-- 对比触发、恢复时间对应的采集读数，并保留确认信息。
SELECT e.id, e.rule_id, e.point_id, e.status, e.triggered_at,
       CAST(e.trigger_value AS DECIMAL(6, 1)) AS trigger_value,
       e.acknowledged_by, e.acknowledged_at, e.recovered_at,
       CAST(e.recovered_value AS DECIMAL(6, 1)) AS recovered_value,
       (t.numeric_value = e.trigger_value AND t.quality = 'GOOD') AS trigger_matches,
       (r.numeric_value = e.recovered_value AND r.quality = 'GOOD') AS recovery_matches
FROM iot_alarm_event e
LEFT JOIN iot_point_history t ON t.point_id = e.point_id AND t.collected_at = e.triggered_at
LEFT JOIN iot_point_history r ON r.point_id = e.point_id AND r.collected_at = e.recovered_at
WHERE e.rule_id = 66001
ORDER BY e.id;

-- 同一读取块的两个点位共用采集时间。每轮应为两条有效样本。
SELECT collected_at,
       CAST(MAX(IF(point_id = 660011, numeric_value, NULL)) AS DECIMAL(6, 1)) AS measured_celsius,
       CAST(MAX(IF(point_id = 660012, numeric_value, NULL)) AS DECIMAL(6, 1)) AS setpoint_celsius,
       COUNT(*) AS samples, SUM(quality = 'GOOD') AS good_samples
FROM iot_point_history
WHERE device_id = 66001 AND point_id IN (660011, 660012)
GROUP BY collected_at
ORDER BY collected_at;
