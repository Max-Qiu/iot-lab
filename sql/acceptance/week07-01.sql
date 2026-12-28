-- 启动自动采集至少 15 秒后在运行期间执行。只查看第 7 周演示库。
USE iot_lab_week07;
SET time_zone = '+08:00';
SET @until = NOW(3);
SET @since = @until - INTERVAL 30 SECOND;

-- 应返回 20 行。设备、任务、回环端口一一对应，点位按功能码分为 4、8、8 个。
SELECT d.id, d.port, d.status, t.interval_ms, COUNT(*) AS points,
       SUM(p.function_code = 1) AS fc01, SUM(p.function_code = 3) AS fc03,
       SUM(p.function_code = 4) AS fc04, COUNT(DISTINCT p.point_code) AS distinct_codes
FROM iot_device d
JOIN iot_collect_task t ON t.device_id = d.id AND t.id = d.id
JOIN iot_point p ON p.device_id = d.id AND p.collect_task_id = t.id
WHERE d.id BETWEEN 77001 AND 77020 AND d.host = '127.0.0.1' AND d.port = 15700 + (d.id - 77000) AND d.unit_id = 1
  AND d.enabled = 1 AND t.enabled = 1 AND p.enabled = 1 AND p.writable = 0
GROUP BY d.id, d.port, d.status, t.interval_ms
ORDER BY d.id;

-- 从点位出发，未收到样本也计入。预期依次覆盖 80、160、160 个点位，最少成功次数至少 2，失败数为 0。
WITH samples AS (
    SELECT p.id, p.function_code, COUNT(IF(h.quality = 'GOOD', 1, NULL)) AS good_count,
           COUNT(IF(h.quality = 'BAD', 1, NULL)) AS bad_count
    FROM iot_point p
    LEFT JOIN iot_point_history h ON h.point_id = p.id AND h.device_id = p.device_id
        AND h.collected_at >= @since AND h.collected_at < @until
    WHERE p.device_id BETWEEN 77001 AND 77020
    GROUP BY p.id, p.function_code
)
SELECT function_code, COUNT(*) AS points, MIN(good_count) AS min_good_per_point,
       SUM(good_count) AS good_samples, SUM(bad_count) AS bad_samples
FROM samples GROUP BY function_code ORDER BY function_code;
