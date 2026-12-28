-- 在同一会话先将 @since、@until 设为验收脚本输出的起止时间，@meter 设为目标电表序号（默认 3）。
USE iot_lab_week07;
SET time_zone = '+08:00';
SET @target = 77000 + COALESCE(@meter, 3);

-- 20 行，每台 17 轮 × 20 点，均有 340 条独立样本。目标设备 90 条 BAD，其他设备 0 条。
SELECT d.id, COUNT(DISTINCT h.point_id) AS points, COUNT(h.id) AS samples,
       COUNT(DISTINCT h.sample_id) AS distinct_samples,
       COUNT(IF(h.quality = 'GOOD', 1, NULL)) AS good_samples,
       COUNT(IF(h.quality = 'BAD', 1, NULL)) AS bad_samples
FROM iot_device d
LEFT JOIN iot_point_history h ON h.device_id = d.id
    AND h.collected_at >= @since AND h.collected_at < @until
WHERE d.id BETWEEN 77001 AND 77020
GROUP BY d.id ORDER BY d.id;

-- 预期 CONNECTION 40、DEVICE_RESPONSE 16、DECODE 2、TIMEOUT 16、NOT_READ 16。
-- 脏值只出现在 A 相功率，原始字节为 7F C0 00 00。
SELECT failure_type, COUNT(*) AS bad_samples, COUNT(DISTINCT point_id) AS affected_points,
       MIN(point_id) AS first_point, MAX(point_id) AS last_point, MIN(raw_value) AS raw_example
FROM iot_point_history
WHERE device_id = @target AND collected_at >= @since AND collected_at < @until AND quality = 'BAD'
GROUP BY failure_type ORDER BY failure_type;

-- 应返回 0 行。按单点检查缺采和异常，避免计数相互抵消。
SELECT p.device_id, p.id, COUNT(h.id) AS samples, SUM(h.quality = 'BAD') AS bad_samples
FROM iot_point p
LEFT JOIN iot_point_history h ON h.point_id = p.id AND h.device_id = p.device_id
    AND h.collected_at >= @since AND h.collected_at < @until
WHERE p.device_id BETWEEN 77001 AND 77020
GROUP BY p.device_id, p.id
HAVING COUNT(h.id) <> 17 OR (p.device_id <> @target AND SUM(h.quality = 'BAD') > 0);
