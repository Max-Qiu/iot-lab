-- 仅限已执行 6.1 旧版 week06.sql、尚无 last_evaluated_at 的库。新库直接执行新版 week06.sql。
USE iot_lab;

ALTER TABLE iot_alarm_rule
    ADD COLUMN last_evaluated_at DATETIME(3) COMMENT '最近判定的有效样本采集时间，UTC，尚未判定时为空' AFTER enabled;

-- 旧事件只能还原最后一次触发或恢复的时间，人工确认时间不属于采集时间。
UPDATE iot_alarm_rule r
JOIN (
    SELECT rule_id, MAX(COALESCE(recovered_at, triggered_at)) AS last_at
    FROM iot_alarm_event
    GROUP BY rule_id
) e ON e.rule_id = r.id
SET r.last_evaluated_at = e.last_at
WHERE r.last_evaluated_at IS NULL;
