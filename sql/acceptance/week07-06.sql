-- 7.6 长跑只读复核。复测时按本次 status.json 修改两个时间，左闭右开，排除预热。
USE iot_lab_week07;
SET time_zone = '+08:00';
SET @since = '2026-12-27 22:14:24.667', @until = '2026-12-28 22:14:24.667';

-- 从实际采集时间独立核对，不依赖启动时的自增序号。逐行对照 points.csv。
SELECT device_id, point_id, COUNT(*) AS samples,
       SUM(quality = 'GOOD') AS good, SUM(quality = 'BAD') AS bad,
       MIN(collected_at) AS first_sample, MAX(collected_at) AS last_sample
FROM iot_point_history FORCE INDEX (PRIMARY)
WHERE collected_at >= @since AND collected_at < @until
GROUP BY device_id, point_id
ORDER BY device_id, point_id;

-- 失败记录按设备和类型汇总，核对受影响点数与故障时刻。
SELECT device_id, failure_type, COUNT(*) AS bad_samples, COUNT(DISTINCT point_id) AS affected_points,
       MIN(collected_at) AS first_failure, MAX(collected_at) AS last_failure
FROM iot_point_history FORCE INDEX (PRIMARY)
WHERE collected_at >= @since AND collected_at < @until AND quality = 'BAD'
GROUP BY device_id, failure_type
ORDER BY device_id, failure_type;
