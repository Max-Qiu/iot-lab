-- 仅限开发库！停止服务后，在仓库根目录用 MySQL 客户端执行。将删除全部业务表和数据。
USE iot_lab;
DROP TABLE IF EXISTS iot_device_command, iot_alarm_event, iot_point_history, iot_alarm_rule, iot_point, iot_collect_task, iot_device;
SOURCE sql/schema.sql
SOURCE sql/data.sql
