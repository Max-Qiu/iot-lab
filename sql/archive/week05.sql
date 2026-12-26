-- 第 5 周：在第 2 周的设备表上执行一次。保留已有的通信状态和最近响应时间。
USE iot_lab;

ALTER TABLE iot_device
    ADD COLUMN last_success_at DATETIME(3) NULL COMMENT '最近成功采集到有效点位值的时间，UTC',
    ADD COLUMN consecutive_failure_count BIGINT NOT NULL DEFAULT 0 COMMENT '连续通信失败次数，按读取尝试计数',
    ADD COLUMN last_error VARCHAR(512) NULL COMMENT '最近通信失败原因，通信恢复后清空',
    ADD COLUMN connection_version BIGINT NOT NULL DEFAULT 0 COMMENT '连接参数或启用状态变更时递增，隔离在途请求';
