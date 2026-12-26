-- 开发库完整表结构。所有 DATETIME 均使用北京时间。
CREATE DATABASE IF NOT EXISTS iot_lab DEFAULT CHARACTER SET utf8mb4;
USE iot_lab;
SET time_zone = '+08:00';

CREATE TABLE `iot_device` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '设备主键',
  `device_code` varchar(64) DEFAULT NULL COMMENT '设备编码',
  `device_name` varchar(100) DEFAULT NULL COMMENT '设备名称',
  `device_type` varchar(32) DEFAULT NULL COMMENT '设备类别',
  `host` varchar(255) DEFAULT NULL COMMENT 'Modbus TCP 主机名或 IP 地址',
  `port` int DEFAULT '502' COMMENT 'Modbus TCP 端口',
  `unit_id` int DEFAULT NULL COMMENT 'Modbus 单元标识',
  `enabled` tinyint DEFAULT '1' COMMENT '是否启用，1 是，0 否',
  `status` varchar(16) DEFAULT 'UNKNOWN' COMMENT '通信状态，UNKNOWN、ONLINE、OFFLINE',
  `last_seen_at` datetime(3) DEFAULT NULL COMMENT '最近收到有效响应的时间，北京时间',
  `last_success_at` datetime(3) DEFAULT NULL COMMENT '最近成功采集到有效点位值的时间，北京时间',
  `consecutive_failure_count` bigint NOT NULL DEFAULT '0' COMMENT '连续通信失败次数，按读取尝试计数',
  `last_error` varchar(512) DEFAULT NULL COMMENT '最近通信失败原因，通信恢复后清空',
  `connection_version` bigint NOT NULL DEFAULT '0' COMMENT '连接参数或启用状态变更时递增，隔离在途请求',
  PRIMARY KEY (`id`),
  KEY `idx_device_code` (`device_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='设备表';

CREATE TABLE `iot_collect_task` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '任务主键',
  `device_id` bigint DEFAULT NULL COMMENT '所属设备 ID',
  `task_name` varchar(100) DEFAULT NULL COMMENT '任务名称',
  `interval_ms` int DEFAULT NULL COMMENT '采集周期，毫秒',
  `timeout_ms` int DEFAULT '2000' COMMENT '单次请求超时时间，毫秒',
  `retry_count` int DEFAULT '0' COMMENT '失败后的额外重试次数',
  `enabled` tinyint DEFAULT '1' COMMENT '是否启用，1 是，0 否',
  PRIMARY KEY (`id`),
  KEY `idx_task_device` (`device_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='采集任务表';

CREATE TABLE `iot_point` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '点位主键',
  `device_id` bigint DEFAULT NULL COMMENT '所属设备 ID',
  `collect_task_id` bigint DEFAULT NULL COMMENT '采集任务 ID，留空表示仅手动试读',
  `point_code` varchar(64) DEFAULT NULL COMMENT '点位编码',
  `point_name` varchar(100) DEFAULT NULL COMMENT '点位名称',
  `function_code` int DEFAULT NULL COMMENT '读取功能码，例如 3 表示 FC03',
  `register_address` int DEFAULT NULL COMMENT '零基起始地址',
  `data_type` varchar(16) DEFAULT NULL COMMENT '数据类型',
  `byte_order` char(4) DEFAULT NULL COMMENT '字节顺序，BOOL 留空',
  `scale_factor` decimal(24,12) DEFAULT NULL COMMENT '比例，BOOL 留空',
  `value_offset` decimal(24,12) DEFAULT NULL COMMENT '偏移量，BOOL 留空',
  `unit` varchar(32) DEFAULT NULL COMMENT '工程单位',
  `enabled` tinyint DEFAULT '1' COMMENT '是否启用，1 是，0 否',
  `writable` tinyint DEFAULT '0' COMMENT '是否允许写入，1 是，0 否',
  PRIMARY KEY (`id`),
  KEY `idx_point_device_code` (`device_id`,`point_code`),
  KEY `idx_point_device_task_enabled` (`device_id`,`collect_task_id`,`enabled`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='设备点位表';

CREATE TABLE `iot_alarm_rule` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '告警规则主键',
  `point_id` bigint NOT NULL COMMENT '监测点位 ID',
  `rule_name` varchar(100) NOT NULL COMMENT '告警规则名称',
  `operator` varchar(2) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL COMMENT '触发比较符，> 为上限，< 为下限',
  `threshold_value` decimal(65,30) NOT NULL COMMENT '触发阈值，使用点位工程单位',
  `recovery_value` decimal(65,30) NOT NULL COMMENT '恢复阈值，达到该值即恢复',
  `severity` varchar(16) NOT NULL COMMENT '告警级别',
  `enabled` tinyint NOT NULL DEFAULT '1' COMMENT '是否启用，1 是，0 否',
  `last_evaluated_at` datetime(3) DEFAULT NULL COMMENT '最近判定的有效样本采集时间，北京时间，尚未判定时为空',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_rule_point_enabled` (`point_id`,`enabled`),
  CONSTRAINT `chk_rule_enabled` CHECK ((`enabled` in (0,1))),
  CONSTRAINT `chk_rule_thresholds` CHECK ((((`operator` = _utf8mb4'>') and (`recovery_value` < `threshold_value`)) or ((`operator` = _utf8mb4'<') and (`recovery_value` > `threshold_value`))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='点位阈值告警规则';

CREATE TABLE `iot_point_history` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '历史记录主键',
  `sample_id` char(36) CHARACTER SET ascii COLLATE ascii_general_ci NOT NULL COMMENT '样本 UUID，重发时保持不变',
  `device_id` bigint NOT NULL COMMENT '采集时所属设备 ID',
  `point_id` bigint NOT NULL COMMENT '点位 ID',
  `numeric_value` decimal(65,30) DEFAULT NULL COMMENT '数值型工程值',
  `numeric_text` varchar(128) DEFAULT NULL COMMENT '仅在 DECIMAL 无法精确表示时保存十进制原值',
  `boolean_value` tinyint DEFAULT NULL COMMENT '布尔型工程值，0 表示假，1 表示真',
  `raw_value` varchar(64) DEFAULT NULL COMMENT '原始字节的十六进制表示，未取得可信字节时为空',
  `quality` varchar(8) NOT NULL COMMENT '采集质量，GOOD 或 BAD',
  `collected_at` datetime(3) NOT NULL COMMENT '采集时间，北京时间，精确到毫秒',
  `failure_type` varchar(32) DEFAULT NULL COMMENT '失败类别，成功时为空',
  `failure_reason` text COMMENT '失败原因，成功时为空',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sample_id` (`sample_id`),
  KEY `idx_point_time_id` (`point_id`,`collected_at`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='点位原始采集历史';

CREATE TABLE `iot_alarm_event` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '告警事件主键',
  `rule_id` bigint NOT NULL COMMENT '触发规则 ID',
  `device_id` bigint NOT NULL COMMENT '触发时所属设备 ID',
  `point_id` bigint NOT NULL COMMENT '触发时监测点位 ID',
  `severity` varchar(16) NOT NULL COMMENT '触发时的告警级别',
  `status` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE 活动，RECOVERED 已恢复',
  `triggered_at` datetime(3) NOT NULL COMMENT '触发样本采集时间，北京时间',
  `trigger_value` decimal(65,30) NOT NULL COMMENT '触发样本工程值',
  `recovered_at` datetime(3) DEFAULT NULL COMMENT '恢复样本采集时间，北京时间，活动时为空',
  `recovered_value` decimal(65,30) DEFAULT NULL COMMENT '恢复样本工程值，活动时为空',
  `acknowledged_at` datetime(3) DEFAULT NULL COMMENT '人工确认时间，北京时间，未确认时为空',
  `acknowledged_by` varchar(100) DEFAULT NULL COMMENT '确认人，未确认时为空',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `active_rule_id` bigint GENERATED ALWAYS AS (if((`status` = _utf8mb4'ACTIVE'),`rule_id`,NULL)) VIRTUAL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_event_active_rule` (`active_rule_id`),
  KEY `idx_event_status_time` (`status`,`triggered_at`,`id`),
  KEY `idx_event_point_time` (`point_id`,`triggered_at`,`id`),
  CONSTRAINT `chk_event_ack` CHECK ((((`acknowledged_at` is null) and (`acknowledged_by` is null)) or ((`acknowledged_at` is not null) and (`acknowledged_at` >= `triggered_at`) and (`acknowledged_by` is not null) and (char_length(trim(`acknowledged_by`)) > 0)))),
  CONSTRAINT `chk_event_recovery` CHECK ((((`status` = _utf8mb4'ACTIVE') and (`recovered_at` is null) and (`recovered_value` is null)) or ((`status` = _utf8mb4'RECOVERED') and (`recovered_at` is not null) and (`recovered_at` >= `triggered_at`) and (`recovered_value` is not null))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='告警触发、确认与恢复事件';

CREATE TABLE `iot_device_command` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '设备命令主键',
  `request_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL COMMENT '全局幂等请求标识，区分大小写',
  `device_id` bigint NOT NULL COMMENT '请求的设备 ID',
  `point_id` bigint NOT NULL COMMENT '请求的点位 ID',
  `target_value` decimal(65,30) NOT NULL COMMENT '请求写入的工程值',
  `requested_by` varchar(100) DEFAULT NULL COMMENT '服务端认证的发起人，未认证的拒绝请求可为空',
  `requested_at` datetime(3) NOT NULL COMMENT '收到请求的时间，北京时间',
  `status` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING 待处理，SUCCESS 成功，FAILED 失败，REJECTED 拒绝，UNKNOWN 执行结果未知',
  `response` text COMMENT '设备响应或处理结果说明，待处理时可为空',
  `completed_at` datetime(3) DEFAULT NULL COMMENT '本次处理完成时间，北京时间，待处理时为空',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_command_request` (`request_id`),
  KEY `idx_command_device_time` (`device_id`,`requested_at`,`id`),
  CONSTRAINT `chk_command_actor` CHECK ((((`requested_by` is null) and (`status` = _utf8mb4'REJECTED')) or ((`requested_by` is not null) and (char_length(trim(`requested_by`)) > 0)))),
  CONSTRAINT `chk_command_request` CHECK ((char_length(trim(`request_id`)) > 0)),
  CONSTRAINT `chk_command_result` CHECK ((((`status` = _utf8mb4'PENDING') and (`completed_at` is null)) or ((`status` in (_utf8mb4'SUCCESS',_utf8mb4'FAILED',_utf8mb4'REJECTED',_utf8mb4'UNKNOWN')) and (`completed_at` is not null) and (`completed_at` >= `requested_at`) and (`response` is not null) and (char_length(trim(`response`)) > 0))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='模拟设备写入命令与审计';
