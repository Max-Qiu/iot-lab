-- 7.7 只读对账。列出整张表的当前空间和本次长跑的逐小时行数。
-- 复测时按 status.json 修改左闭右开窗口，统计时刻以本次预热结束为起点。
USE iot_lab_week07;
SET time_zone = '+08:00';
SET @since = '2026-12-27 22:14:24.667', @until = '2026-12-28 22:14:24.667';

-- 数据与二级索引大小来自 InnoDB 统计，可能有缓存，不能用 TABLE_ROWS 代替实际样本数。
SELECT NOW(3) AS checked_at, DATA_LENGTH AS data_bytes, INDEX_LENGTH AS index_bytes,
       DATA_FREE AS free_bytes
FROM information_schema.TABLES
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'iot_point_history';

SELECT COUNT(*) AS total_rows, SUM(collected_at < @since) AS earlier_rows,
       SUM(collected_at >= @since AND collected_at < @until) AS run_rows,
       SUM(collected_at >= @until) AS later_rows
FROM iot_point_history;

SELECT TIMESTAMPDIFF(HOUR, @since, collected_at) + 1 AS hour_no,
       COUNT(*) AS samples, SUM(quality = 'GOOD') AS good, SUM(quality = 'BAD') AS bad
FROM iot_point_history FORCE INDEX (PRIMARY)
WHERE collected_at >= @since AND collected_at < @until
GROUP BY hour_no ORDER BY hour_no;
