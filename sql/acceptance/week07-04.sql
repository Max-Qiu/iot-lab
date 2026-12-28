-- 从本次 summary.csv 任选一行，将 start_time、end_time 分别赋给 @since、@until 后执行。
-- 三个中断窗口均为 2 轮。Redis 中断应入库 800 条，MySQL 整库中断为 0 条。
-- 历史表锁定窗口在 7.4 或关闭重试时为 0 条，7.5 恢复并补写后为 800 条。
-- 按原采集时间对账，结合 samples.csv 的 ID 和补写标记区分故障期样本与恢复后新采的样本。
USE iot_lab_week07;
SET time_zone = '+08:00';

SELECT @since AS start_time, @until AS end_time, COUNT(*) AS stored_samples,
       COUNT(DISTINCT sample_id) AS distinct_ids, COUNT(DISTINCT point_id) AS points,
       COUNT(IF(quality = 'BAD', 1, NULL)) AS bad_samples
FROM iot_point_history
WHERE device_id BETWEEN 77001 AND 77020 AND collected_at >= @since AND collected_at < @until;

-- 从配置出发保留空窗口，按设备核对每个点的最少、最多样本数。
WITH per_point AS (
    SELECT p.device_id, p.id, COUNT(h.id) AS samples
    FROM iot_point p
    LEFT JOIN iot_point_history h ON h.device_id = p.device_id AND h.point_id = p.id
        AND h.collected_at >= @since AND h.collected_at < @until
    WHERE p.device_id BETWEEN 77001 AND 77020
    GROUP BY p.device_id, p.id
)
SELECT device_id, COUNT(*) AS points, MIN(samples) AS min_samples, MAX(samples) AS max_samples
FROM per_point GROUP BY device_id ORDER BY device_id;
