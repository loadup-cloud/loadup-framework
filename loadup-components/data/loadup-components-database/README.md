# Database 组件接入手册

提供 Spring Data JDBC 和 Spring JDBC 集成、PostgreSQL / MySQL 固定库、事务及业务 ID 分配。每个部署选择一种数据库，宿主负责数据源、驱动和业务迁移。

用 `TransactionGuard.requireWritable(error)` 检查活动事务可写，`requireWritable(jdbc, error)` 额外校验数据源绑定，`requireActive(jdbc, error)` 检查读写均可的事务，`requireAbsent(error)` 限制事务外调用。

## Maven 依赖

导入 Framework BOM 后添加运行时组件。

```xml
<dependency>
    <groupId>io.github.loadup-cloud</groupId>
    <artifactId>loadup-components-database</artifactId>
</dependency>
```

组件引入 Spring Data JDBC，使用共享 Spring `Clock`，为继承 `BaseDO` 的聚合启用自动审计，并为单数据源提供 JDBC 事务管理器。同一 Spring 事务中的 Repository 和显式 JDBC 操作共享连接与回滚边界。

## 固定 schema 与迁移

单个部署使用一个租户和一套固定 schema。`loadup.database.schema` 同时配置连接池和 Flyway。校验规则为 `[a-z_][a-z0-9_]{0,62}`，`public` 和 `pg_` 保留。

```yaml
loadup:
  database:
    schema: customer_a_payment
spring:
  datasource:
    url: ${PAYMENT_JDBC_URL}
    username: ${PAYMENT_JDBC_USERNAME}
    password: ${PAYMENT_JDBC_PASSWORD}
```

- Hikari `schema` 或 JDBC URL 的 `currentSchema` 如有显式配置，必须与目标一致。启动拒绝非空的 Hikari `connection-init-sql` 和 JDBC `options`，包括 Hikari 提供的驱动属性。
- PostgreSQL 启动校验 `current_schema()` 和完整 `search_path`。搜索路径只能包含配置的 schema，应用运行账号需获得相应权限。
- MySQL 选择 8.0.17 或以上版本，JDBC URL 中的数据库名与 `loadup.database.schema` 一致。启动通过 `SELECT DATABASE()` 校验实际连接目标。MySQL JDBC URL 会让框架默认选用 READ COMMITTED 以及 Task、GlobalUnique 的 MySQL 方言。
- 启用 Flyway 时，按数据库添加 JDBC 驱动和 Flyway 数据库模块。PostgreSQL 使用 `org.postgresql:postgresql` 和 `org.flywaydb:flyway-database-postgresql`，MySQL 使用 `com.mysql:mysql-connector-j` 和 `org.flywaydb:flyway-mysql`。在 `spring.flyway.locations` 中显式选择 `classpath:db/migration/<归属>/{vendor}/<应用或模块>`。路径中的 `{vendor}` 按实际 JDBC 产品解析为 `postgresql` 或 `mysql`。共享 SQL 使用同一归属的 `common` 目录。
- Flyway 的启用、脚本目录、历史表、初始化 SQL 和校验选项均使用 `spring.flyway.*`。LoadUp 使用 `loadup.database.schema` 作为唯一迁移 schema。设置 `spring.flyway.enabled=false` 可关闭 Flyway。
- 组件版本化迁移位于各组件资源的 `db/migration/framework/{postgresql,mysql}/<component>` 目录，宿主在 `spring.flyway.locations` 中选择所需目录；可配置表前缀的组件通过 Flyway placeholder 绑定前缀。组件表模板保留用于编程建表。开发期结构变化直接更新初始脚本和组件迁移。

Task、Scheduler 和 Transfer 使用同一数据源。部署身份通过 `DeploymentIdentity` 表达，锁、AsyncResult 和 DFS 使用各自配置的部署命名空间。

## 持久化接入

1. 在 infrastructure 定义持久化对象。使用 Spring Data JDBC 映射时标注 `@Table`，继承映射 ID、创建时间和更新时间的 `BaseDO`。`BaseDO` 实现 `Persistable`，以 `id == null || createdAt == null` 判断新记录，使预先分配的字符串 ID 仍走插入路径并写入创建时间。
2. 简单单表聚合写入使用窄 Repository 的 `save`/`saveAll` 或 `JdbcAggregateTemplate` 的 `insert`/`update`。组件在存在 `JdbcMappingContext` 时启用 Spring Data JDBC Auditing，自动审计使用共享 `Clock` 的时区写入 `created_at` 和 `updated_at`；更新只刷新 `updated_at`，创建时间由 `@InsertOnlyProperty` 保护。多时钟应用以 `@Primary` 指定共享审计时钟，独立租约时钟按名称注入。聚合写入的业务代码不再手动赋值审计时间。需要定制时间来源时可提供同名 `loadupJdbcDateTimeProvider` Bean。
3. 复杂筛选、显式投影、分页、行锁、条件更新及批处理使用 `JdbcClient` 或 `NamedParameterJdbcTemplate`。自动审计不处理手写 SQL：插入显式写入 `created_at`、`updated_at`，更新显式写入 `updated_at` 并保留原 `created_at`；支付、关闭、发布或过期等业务时间字段由业务显式赋值。绑定参数，固定或白名单化排序列，状态/版本条件更新必须检查影响行数；不得为自动填时间放弃原子条件更新。
4. 由业务 SQL 决定删除。需要保留历史时显式定义状态与读写条件，删除记录使用 `DELETE`。显式写入复用 `IdGenerator` 和共享 `Clock`。

## 业务 ID 与序列

启用 Sequence 时，默认 `IdGenerator` 为 `BusinessIdGenerator`。新增记录的代理主键由写入方显式调用 `IdGenerator.generate()` 生成，默认长度为 32 个字符，配置扩展码后最长为 64 个字符。写入时保留已有 ID，以及来源系统标识、共享主键或复合主键。消费应用可以提供单一 `IdGenerator` Bean 替换默认实现。关闭 `loadup.database.sequence.enabled` 时必须提供替代实现。

Sequence 默认开启，号段分配器根据 JDBC 连接元数据选择 SQL。Framework 提供版本化迁移
`db/migration/framework/{postgresql,mysql}/sequence/V20260101000005__create_sequence_allocation.sql`，表名和约束名使用
`${sequenceTablePrefix}` 占位符。应用把对应方言目录加入 `spring.flyway.locations`，并用 Flyway placeholder 绑定运行时前缀：

```yaml
spring:
  flyway:
    locations:
      - classpath:db/migration/framework/postgresql/sequence
    placeholders:
      sequenceTablePrefix: ${loadup.database.sequence.table-prefix:loadup_}
```

使用版本化迁移时不再复制 `db/sequence/**/schema.sql`。号段表名由 `loadup.database.sequence.table-prefix` 配置，默认前缀为 `loadup_`。
例如 `ops_` 对应 `ops_sequence_allocation`。前缀支持空字符串。非空时以小写字母开头，只含小写 ASCII 字母、数字或下划线，最长 43 个字符。

需要编程建表的测试或工具可把绑定后的 `SequenceProperties` 和迁移连接传给组件：

```java
ScriptUtils.executeSqlScript(connection, SequenceSchema.initialScript(connection, sequenceProperties));
```

占位符值必须与 `loadup.database.sequence.table-prefix` 指向同一配置项。

每个编码站点应有一个权威分配数据库。故障切换或恢复时保留已提交的分配上界，限制序列行被删除或重置。

```yaml
loadup:
  database:
    sequence:
      enabled: true
      table-prefix: loadup_
      step: 10000
      max-scopes: 1024
      prefetch-threads: 2
      queue-capacity: 256
      wait-timeout: 3s
    business-id:
      data-version: 0
      system-version: 1
      event-code: "00000000"
      extension-code: ""
      site-id: 1
      shard: 0
```

默认元数据为数据版本 0、系统版本 1、事件码 `00000000`、空扩展、站点 000 和分片 000。通用持久化 ID 使用 `00000000`，显式业务生成可使用已登记的事件码。使用默认作用域的实体共享其每日八位容量。独立的发号数据库需明确站点所有权。

注入 `BusinessIdGenerator` 后可复用不可变的命令元数据。

```java
BusinessIdCommand command = new BusinessIdCommand(
        0, 1, "11000000", "", 1, 440);
String businessId = generator.generate(command);
String[] businessIds = generator.generateBatch(command, 100);
BusinessIdParts parts = formatter.parse(businessId);
```

编码顺序为日期（8）、数据版本（1）、系统版本（1）、事件码（8）、扩展（0 至 32）、站点（3）、分片（3）、序列（8）。总长度为 32 至 64，数字保留前导零。每次调用从共享 `Clock` 的时区取一次日期。日期、版本、事件及站点决定分配作用域，分片和扩展共享计数。每个作用域每日最多分配 99,999,999 个号码，含未用完的保留号码。

`shard` 是 000 至 999 的逻辑桶，调用方按稳定路由规则传入，例如按客户路由的版本化散列。需要基于序号路由时组合数值 Sequence 和格式器。分片字段用于业务标识和路由。

需要纯数字时注入 `Sequence`。

```java
SequenceScope scope = new SequenceScope("payment", LocalDate.now(clock), 99_999_999L);
long number = sequence.next(scope);
long[] batch = sequence.nextBatch(scope, 100);
```

热点调用可复用已计算缓存键的 `SequenceScope`。日期为空表示持久作用域。唯一性在单个作用域内成立，最大值首次建立后固定。`nextBatch` 支持 1 至 10,000，可跨不连续区间，失败时不返回部分批次，已消耗号码仍保留。业务幂等复用已保存的 ID。

## 容量与接入检查

正常发号使用内存区间，冷启动和补段需要数据库连接。预取、缓存、独立事务、失败冷却与淘汰策略见 [数据库架构](ARCHITECTURE.md#序列分配)。号码允许跳号，业务排序使用自己的顺序字段。

存在共享 `MeterRegistry` 时，组件记录 `loadup.database.sequence.issued`、`loadup.database.sequence.refill` 和 `loadup.database.sequence.failures`。失败指标使用低基数的 `reason` 枚举。部署验收检查固定 schema、数据库权限、冷启动与补段延迟，并演练分配数据库切换和恢复。

需要验证该组件时可执行以下定向验证，数据库集成测试需要 Docker、PostgreSQL 和 MySQL 容器。

```shell
mvnd clean verify -pl :loadup-components-database \
  -Dtest=BusinessIdTest,SegmentSequenceTest \
  -Dit.test=DatabaseSequenceIT,DatabaseSequenceMySqlIT,JdbcAuditingIT
```

[数据库架构](ARCHITECTURE.md)

## 组件日志

宿主启用 Observability 后，Spring 代理 JdbcTemplate 的慢操作写入 database/slow-sql.log，默认阈值 500ms，包含连接获取及结果处理，不采集 SQL 和绑定值。 目录、阈值及归档见 [Observability](../../platform/loadup-components-observability/README.md#组件日志)。
