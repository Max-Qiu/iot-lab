# IoT-Lab 项目规范

## 目录说明

- `backend/` 存放 Java 后端工程和 Maven 父 POM。
- `frontend/` 存放 Vue 前端工程。
- `simulator/` 存放设备模拟器和联调脚本。
- `sql/` 存放数据库建表、升级和验收脚本。
- `docs/` 存放协议资料、OpenAPI 文档和学习报告。

## 编码规范

- 修改后端代码或编写 Java 示例前，必须阅读并遵循 [后端编码规范](backend/AGENTS.md)。
- 源文件使用 UTF-8 编码，注释和项目文档使用中文。

## 北京时间与开发库

- 开发环境的系统和 JVM 默认时区为北京时间（UTC+08:00）。MySQL 业务事件使用 DATETIME(3)，接口与历史查询使用 `yyyy-MM-dd HH:mm:ss.SSS`，不带时区后缀。
- 前端直接展示接口和 WebSocket 返回的时间字符串，空值用 `—` 占位。页面、图表提示和无障碍标签不附加时区名称。查询输入只补齐接口格式，快捷范围、刷新时间和图表刻度使用浏览器本地时间，不指定时区或加减偏移。
- 前端不手动解析时间字符串。历史接口只返回分页信息和原始样本。历史曲线将时间原文交给 ECharts，遇到 `BAD` 样本时断线并标记失败，不根据采集周期推断漏采或插入虚拟样本。
- Redis 使用 Unix 毫秒时间戳，禁止给时间戳加减八小时。
- Java 业务时间使用 `LocalDateTime`，直接调用 `LocalDateTime.now()`，不再封装时间工具类。采集样本和设备响应时间保留毫秒精度。
- 调度和 Redis 毫秒时间戳转换可使用 `Instant`。读写 Redis 时使用 Java 原生 API 和 `ZoneId.systemDefault()`。耗时计算使用 `System.nanoTime()`。
- 更新表结构时同步维护仓库根目录的 `sql/schema.sql` 和 `sql/data.sql`。归档脚本仅供回顾。`sql/reset.sql` 只用于明确允许清空的开发库，重置前备份配置，清理缓存仅限项目键。
