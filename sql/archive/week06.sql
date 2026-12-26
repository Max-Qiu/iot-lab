-- 第 6 周：在第 5 周开发库新增三张表。保留事件和命令，不随设备或点位删除。
USE iot_lab;

CREATE TABLE IF NOT EXISTS iot_alarm_rule (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '告警规则主键',
    point_id        BIGINT NOT NULL COMMENT '监测点位 ID',
    rule_name       VARCHAR(100) NOT NULL COMMENT '告警规则名称',
    `operator`      VARCHAR(2) COLLATE utf8mb4_0900_bin NOT NULL COMMENT '触发比较符，> 为上限，< 为下限',
    threshold_value DECIMAL(65, 30) NOT NULL COMMENT '触发阈值，使用点位工程单位',
    recovery_value  DECIMAL(65, 30) NOT NULL COMMENT '恢复阈值，达到该值即恢复',
    severity        VARCHAR(16) NOT NULL COMMENT '告警级别',
    enabled         TINYINT NOT NULL DEFAULT 1 COMMENT '是否启用，1 是，0 否',
    last_evaluated_at DATETIME(3) COMMENT '最近判定的有效样本采集时间，UTC，尚未判定时为空',
    create_time     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    KEY idx_rule_point_enabled (point_id, enabled),
    CONSTRAINT chk_rule_enabled CHECK (enabled IN (0, 1)),
    CONSTRAINT chk_rule_thresholds CHECK (
        (`operator` = '>' AND recovery_value < threshold_value) OR
        (`operator` = '<' AND recovery_value > threshold_value)
    )
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '点位阈值告警规则';

CREATE TABLE IF NOT EXISTS iot_alarm_event (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '告警事件主键',
    rule_id         BIGINT NOT NULL COMMENT '触发规则 ID',
    device_id       BIGINT NOT NULL COMMENT '触发时所属设备 ID',
    point_id        BIGINT NOT NULL COMMENT '触发时监测点位 ID',
    severity        VARCHAR(16) NOT NULL COMMENT '触发时的告警级别',
    `status`        VARCHAR(16) COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE 活动，RECOVERED 已恢复',
    triggered_at    DATETIME(3) NOT NULL COMMENT '触发样本采集时间，UTC',
    trigger_value   DECIMAL(65, 30) NOT NULL COMMENT '触发样本工程值',
    recovered_at    DATETIME(3) COMMENT '恢复样本采集时间，UTC，活动时为空',
    recovered_value DECIMAL(65, 30) COMMENT '恢复样本工程值，活动时为空',
    acknowledged_at DATETIME(3) COMMENT '人工确认时间，UTC，未确认时为空',
    acknowledged_by VARCHAR(100) COMMENT '确认人，未确认时为空',
    create_time     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    -- 恢复后生成 NULL，唯一索引允许同一规则保留多次历史事件。人工确认不释放占位。
    active_rule_id  BIGINT GENERATED ALWAYS AS (IF(`status` = 'ACTIVE', rule_id, NULL)) VIRTUAL,
    UNIQUE KEY uk_event_active_rule (active_rule_id),
    KEY idx_event_status_time (`status`, triggered_at, id),
    KEY idx_event_point_time (point_id, triggered_at, id),
    CONSTRAINT chk_event_recovery CHECK (
        (`status` = 'ACTIVE' AND recovered_at IS NULL AND recovered_value IS NULL) OR
        (`status` = 'RECOVERED' AND recovered_at IS NOT NULL AND recovered_at >= triggered_at AND recovered_value IS NOT NULL)
    ),
    CONSTRAINT chk_event_ack CHECK (
        (acknowledged_at IS NULL AND acknowledged_by IS NULL) OR
        (acknowledged_at IS NOT NULL AND acknowledged_at >= triggered_at AND
         acknowledged_by IS NOT NULL AND CHAR_LENGTH(TRIM(acknowledged_by)) > 0)
    )
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '告警触发、确认与恢复事件';

CREATE TABLE IF NOT EXISTS iot_device_command (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '设备命令主键',
    request_id     VARCHAR(64) COLLATE utf8mb4_0900_bin NOT NULL COMMENT '全局幂等请求标识，区分大小写',
    device_id      BIGINT NOT NULL COMMENT '请求的设备 ID',
    point_id       BIGINT NOT NULL COMMENT '请求的点位 ID',
    target_value   DECIMAL(65, 30) NOT NULL COMMENT '请求写入的工程值',
    requested_by   VARCHAR(100) COMMENT '服务端认证的发起人，未认证的拒绝请求可为空',
    requested_at   DATETIME(3) NOT NULL COMMENT '收到请求的时间，UTC',
    `status`       VARCHAR(16) COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'PENDING'
                   COMMENT 'PENDING 待处理，SUCCESS 成功，FAILED 失败，REJECTED 拒绝，UNKNOWN 执行结果未知',
    response       TEXT COMMENT '设备响应或处理结果说明，待处理时可为空',
    completed_at   DATETIME(3) COMMENT '本次处理完成时间，UTC，待处理时为空',
    create_time    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_command_request (request_id),
    KEY idx_command_device_time (device_id, requested_at, id),
    CONSTRAINT chk_command_request CHECK (CHAR_LENGTH(TRIM(request_id)) > 0),
    CONSTRAINT chk_command_actor CHECK (
        (requested_by IS NULL AND `status` = 'REJECTED') OR
        (requested_by IS NOT NULL AND CHAR_LENGTH(TRIM(requested_by)) > 0)
    ),
    CONSTRAINT chk_command_result CHECK (
        (`status` = 'PENDING' AND completed_at IS NULL) OR
        (`status` IN ('SUCCESS', 'FAILED', 'REJECTED', 'UNKNOWN') AND completed_at IS NOT NULL
         AND completed_at >= requested_at AND response IS NOT NULL AND CHAR_LENGTH(TRIM(response)) > 0)
    )
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '模拟设备写入命令与审计';
