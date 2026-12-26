-- 第 4 周：先执行 week02.sql 建库。历史独立保留，不随设备或点位删除。
USE iot_lab;

CREATE TABLE IF NOT EXISTS iot_point_history (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '历史记录主键',
    sample_id       CHAR(36) CHARACTER SET ascii NOT NULL COMMENT '样本 UUID，重发时保持不变',
    device_id       BIGINT NOT NULL COMMENT '采集时所属设备 ID',
    point_id        BIGINT NOT NULL COMMENT '点位 ID',
    numeric_value   DECIMAL(65, 30) COMMENT '数值型工程值',
    numeric_text    VARCHAR(128) COMMENT '仅在 DECIMAL 无法精确表示时保存十进制原值',
    boolean_value   TINYINT COMMENT '布尔型工程值，0 表示假，1 表示真',
    raw_value       VARCHAR(64) COMMENT '原始字节的十六进制表示，未取得可信字节时为空',
    quality         VARCHAR(8) NOT NULL COMMENT '采集质量，GOOD 或 BAD',
    collected_at    DATETIME(3) NOT NULL COMMENT '采集时间，UTC，精确到毫秒',
    failure_type    VARCHAR(32) COMMENT '失败类别，成功时为空',
    failure_reason  TEXT COMMENT '失败原因，成功时为空',
    create_time     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    UNIQUE KEY uk_sample_id (sample_id),
    KEY idx_point_time_id (point_id, collected_at, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '点位原始采集历史';
