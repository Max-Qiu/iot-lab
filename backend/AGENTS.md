# IoT-Lab 编码规范

## Java 类型、格式与命名

- 所有 Java 变量使用显式类型，禁止使用 `var` 和 Lombok 的 `val`、`var`。
- 此规则适用于业务代码、测试代码和 Java 示例，包括循环变量和 try-with-resources 中的资源声明。
- 源文件使用 UTF-8 编码，每级缩进使用 4 个空格。
- 类名使用大驼峰，方法名和变量名使用小驼峰，常量名使用大写字母和下划线。
- 变量名应体现含义和单位，例如 `timeoutMs`、`registerCount`、`byteCount`。
- import 的分组和排序交给 IntelliJ IDEA 的 Optimize Imports 处理。AI 修改代码时只增删必要的 import，保留其他 import 的相对顺序。
- 即使实体使用了 `@Accessors(chain = true)`，也要先创建对象，再逐行调用 setter。每次调用独占一条语句。MyBatis-Plus 查询和更新条件同样逐条追加，禁止链式拼接。

## Java 格式化与提交

- 在 `backend/` 目录执行 Maven 命令。Spotless 使用 `eclipse-formatter.xml` 设置 4 空格缩进和 120 列目标行宽，关闭 `//` 行注释和 Javadoc 的自动格式化，其余排版沿用 Eclipse JDT 默认值。
- `mvn spotless:check` 只检查格式，`mvn spotless:apply` 会改写源码。日常修改时保留现有风格，未经明确授权不对整个项目执行格式化。
- 用户授权 AI 提交时，仅对本次拟提交的 Java 文件执行格式化，使用 `-DspotlessFiles` 限定路径正则。复核暂存差异，保留部分暂存文件中未暂存的改动。

## 注释与控制台输出

- 使用中文注释解释设计原因、协议约定和边界条件，避免重复代码已清楚表达的内容。
- 使用 `System.out.println`、`System.out.printf` 等方法时，提示语和字段名称使用中文。协议标识、十六进制报文和计量单位保留原样。
- Entity、Request、VO 和配置类的每个字段都要有中文 Javadoc，说明业务含义，必要时注明单位、取值范围和空值含义。VO 与 Entity 中含义相同的字段沿用 Entity 的描述。对 `record`，在类型 Javadoc 中用 `@param` 逐项说明组件。
- Controller 的每个接口方法都写中文 Javadoc。首行写接口名称，用 `@param` 说明参数，有返回值时用 `@return` 说明响应内容。按 [.apifox-helper.properties](.apifox-helper.properties) 的规则，在方法上用 `@folder 一级/二级` 指定 Apifox 目录，例如 `@folder 设备管理/点位`。同一 Controller 中的不同业务分别归类，禁止在类上统一指定目录。

## Spring 分层与依赖注入

- Service、Controller 和其他 Spring 业务组件使用 Lombok `@RequiredArgsConstructor` 和 `private final` 字段进行构造器注入，禁止使用 `@Resource` 或 `@Autowired` 字段注入。
- Controller 负责接收参数、触发 DTO 校验、调用 Service、转换响应并设置 HTTP 状态。有返回值的 Service 调用先赋给显式类型的局部变量，再转换或返回。
- Service 负责业务校验、事务和数据访问。查询、排序和更新条件在 Service 中构建，Controller 中不创建 Wrapper。
- Controller 和 Service 均禁止直接注入 Mapper。实体 Service 继承 `ServiceImpl<XxxMapper, Xxx>`，通过继承的 `save`、`getById`、`list` 等方法访问本实体。需要自定义 SQL 时，由对应实体 Service 封装对自身 `baseMapper` 的调用。
- 继承 `ServiceImpl` 的类必须按第二个泛型参数命名为 `{实体类名}Service`。例如 `ServiceImpl<IotCollectTaskMapper, IotCollectTask>` 对应 `IotCollectTaskService`，不得省略实体名的一部分或追加用途后缀。
- 跨实体操作通过各自的 Service 完成。涉及多方依赖时，由独立的业务 Service 组织调用，避免实体 Service 循环注入。例如 `MeterReadService` 调用设备、点位和任务 Service 完成采集，按业务职责命名。
- 各业务模块维护自己的 Service 层。同一实体在不同模块中需要独立 Service 时，用包名区分，类名保持一致。共享模块只提取跨模块复用的业务逻辑，协议模块不依赖服务端的实体和 Mapper。

## REST 接口与数据传输对象

- 遵循项目的 REST 约定。查询用 GET，创建、连接测试、单点试读和手动采集用 POST，完整更新用 PUT，删除用 DELETE。资源 ID 使用 `@PathVariable`，查询条件使用 `@RequestParam` 或查询对象。接口路径、请求结构和响应状态码与 OpenAPI 文档保持一致。
- Controller 类上禁止添加 `@Validated`。JSON 请求体参数使用 `@Valid @RequestBody`，字段约束写在 Request 中。需要分组校验时，在请求体参数上用 `@Validated(校验组.class)` 指定分组。
- 校验 `@RequestParam`、`@PathVariable` 时，在方法上添加 `@Validated`，在对应参数上声明 `@Positive`、`@Min` 等具体约束。
- DTO 校验字段格式、长度和取值范围。Service 校验编码唯一性、设备与任务归属等业务规则。读取数据库配置时也要校验功能码、数据类型和地址范围，防止手动录入的数据绕过接口校验。
- 按用途命名请求类，如 `XxxQueryRequest`、`XxxCreateRequest`、`XxxUpdateRequest`。新增和修改的字段与校验规则相同时可复用 `XxxRequest`。仅在两者共用请求类且需要分组校验时使用 `XxxFormRequest`。
- 响应视图命名为 `XxxVO`。由实体转换时提供静态工厂方法 `from(Entity)`，只返回接口需要的字段。
- VO 的 `LocalDateTime` 字段使用 `@JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss.SSS")`，与 OpenAPI 的北京时间格式保持一致。

## Spring 配置项读取

- 同一前缀下有两个及以上相关的应用配置项时，提取到所属模块 `properties` 包下的 `XxxProperties` 类。使用 `@Component` 和 `@ConfigurationProperties(prefix = "...")` 注册，禁止再用 `@EnableConfigurationProperties` 重复注册。
- 配置类使用 `@Getter`、`@Setter` 提供访问方法。按配置层级使用静态嵌套类并初始化嵌套对象。配置字段显式设置默认值，并在 Javadoc 中写明用途、单位和默认值。从 `@Value` 迁移时保留原有默认值。必须由环境提供的凭据不在代码中设置默认值。
- 使用方通过构造器注入配置类。仅当配置项独立且同前缀下没有其他相关项时，才使用 `@Value`，例如在 `@Bean` 方法参数上读取单个 URL。
- 区分应用配置和设备配置。设备地址、Unit ID、点位解码规则和任务超时等从数据库读取，禁止在配置类中重复维护。

## MyBatis-Plus 查询与更新

- 优先使用 `LambdaQueryWrapper` 和 `LambdaUpdateWrapper`，通过方法引用指定字段。声明变量时写明实体类型，构造时使用菱形运算符。

```java
LambdaQueryWrapper<IotPoint> query = new LambdaQueryWrapper<>();
query.eq(IotPoint::getDeviceId, deviceId);
query.eq(IotPoint::getCollectTaskId, taskId);
query.eq(IotPoint::getEnabled, 1);
query.orderByAsc(IotPoint::getRegisterAddress);
List<IotPoint> points = list(query);
```

- 局部更新只写本次需要变更的字段。允许为存在性、权限或状态校验读取完整实体，禁止修改后通过 `updateById`、`updateBatchById` 或 `saveOrUpdate` 整行回写。未修改的非空字段也可能进入 UPDATE，覆盖并发修改或把旧的 `update_time` 写回数据库。
- 单条按 ID 更新且无需置空时，新建实体，只设置主键和待修改字段。使用前确认未赋值的字段会被跳过，尤其注意基本类型默认值、字段初始化值和 `FieldStrategy.ALWAYS`。

```java
IotDevice device = new IotDevice();
device.setId(deviceId);
device.setEnabled((byte) 0);
boolean updated = updateById(device);
```

- 需要显式置空、限定所属设备或校验旧状态时，使用 `LambdaUpdateWrapper`。把前置条件写入同一条 UPDATE 的 WHERE 子句，检查更新结果。默认的 `NOT_NULL` 策略会跳过值为 null 的实体字段，解除任务分配时应显式清空 `collect_task_id`。

```java
LambdaUpdateWrapper<IotPoint> updateWrapper = new LambdaUpdateWrapper<>();
updateWrapper.eq(IotPoint::getId, pointId);
updateWrapper.eq(IotPoint::getDeviceId, deviceId);
updateWrapper.set(IotPoint::getCollectTaskId, null);
boolean updated = update(updateWrapper);
```

## MySQL 创建时间与更新时间

表中使用 `create_time`、`update_time` 时，由 MySQL 自动维护。只追加、不更新的日志或历史采样表可以省略 `update_time`。

```sql
create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间'
```

- Entity 只使用普通的 `@TableField("create_time")` 和 `@TableField("update_time")` 映射。禁止用 `fill = FieldFill.INSERT`、`fill = FieldFill.INSERT_UPDATE` 或 `MetaObjectHandler` 填充这两个字段。
- 新增和更新时不调用实体的 `setCreateTime`、`setUpdateTime`，也不在 Wrapper 或自定义 SQL 中为这两列赋值。其他列的值实际改变时由数据库刷新 `update_time`。VO 可以读取并展示这两个时间。
- 设备最近响应时间 `last_seen_at`、采集时间 `collected_at` 按业务事件发生时刻记录，不能用行的创建时间或更新时间代替。

## Redis 键名

- 手写键名以 `iot` 为前缀，固定部分使用小写，单词间使用下划线，层级间用单冒号分隔，例如 `iot:device:{id}:last_seen`。动态标识保留原值。公共前缀提取为常量，键名构建集中管理，避免在业务代码中散落拼接逻辑。
- Spring Cache 自动生成的 `缓存名::key` 与手写业务键分开管理，禁止在业务键中手写双冒号。

## 资源与异常处理

- 及时关闭由当前代码负责管理的连接和流，优先使用 try-with-resources。
- 包装异常时保留原始异常，区分连接失败、超时、设备异常响应和解码失败。

## 北京时间与开发库

- 开发环境的系统和 JVM 默认时区为北京时间（UTC+08:00）。MySQL 业务事件使用 DATETIME(3)，接口与历史查询使用 `yyyy-MM-dd HH:mm:ss.SSS`，不带时区后缀。
- 前端直接展示接口和 WebSocket 返回的时间字符串，空值用 `—` 占位。页面、图表提示和无障碍标签不附加时区名称。查询输入只补齐接口格式，快捷范围、刷新时间和图表刻度使用浏览器本地时间，不指定时区或加减偏移。
- 前端不手动解析时间字符串。历史接口只返回分页信息和原始样本。历史曲线将时间原文交给 ECharts，遇到 `BAD` 样本时断线并标记失败，不根据采集周期推断漏采或插入虚拟样本。
- Redis 使用 Unix 毫秒时间戳，禁止给时间戳加减八小时。
- Java 业务时间使用 `LocalDateTime`，直接调用 `LocalDateTime.now()`，不再封装时间工具类。采集样本和设备响应时间保留毫秒精度。
- 调度和 Redis 毫秒时间戳转换可使用 `Instant`。读写 Redis 时使用 Java 原生 API 和 `ZoneId.systemDefault()`。耗时计算使用 `System.nanoTime()`。
- 更新表结构时同步维护仓库根目录的 `sql/schema.sql` 和 `sql/data.sql`。归档脚本仅供回顾。`sql/reset.sql` 只用于明确允许清空的开发库，重置前备份配置，清理缓存仅限项目键。
