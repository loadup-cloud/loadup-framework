# Database 组件架构

## 持久化边界

组件为 Spring Data JDBC 和 Spring JDBC 提供持久化约定、共享事务、固定 schema、Flyway 装配以及 ID 和序列能力。宿主选择数据源、驱动和部署迁移。简单单表查询和写入可使用 Repository 与 `JdbcAggregateTemplate`，由自动审计维护创建和更新时间；复杂筛选、加锁、条件更新、批处理及手写 SQL 使用参数化 JDBC，显式维护审计和业务时间。

```mermaid
flowchart TD
    Gateway["Infrastructure Gateway"] --> Repository["Spring Data JDBC"]
    Gateway --> JDBC["Spring JdbcClient"]
    Gateway --> ID["IdGenerator"]
    Repository --> Tx["Spring 事务连接"]
    JDBC --> Tx
    Config["loadup.database.schema"] --> Pool["Hikari 固定物理连接 schema"]
    Config --> Flyway["Flyway defaultSchema 与 schemas"]
    Config --> Verifier["启动验证连接目标"]
    Pool --> Tx
    Tx --> Schema["固定 PostgreSQL schema 或 MySQL database"]
    Flyway --> Schema
```

`BaseDO` 维护公共字段并实现 `Persistable<String>`。应用显式分配主键。自动审计在存在 `JdbcMappingContext` 时通过 `@EnableJdbcAuditing` 启用，由 `ClockDateTimeProvider`（Bean 名 `loadupJdbcDateTimeProvider`）使用共享业务 Clock 及其时区。

| 字段 | 列 | 类型 | 行为 |
| --- | --- | --- | --- |
| `id` | `id` | `VARCHAR(64)` | 显式赋值，Spring Data `@Id` 映射 |
| `createdAt` | `created_at` | `TIMESTAMP(6)` | `@CreatedDate` 与 `@InsertOnlyProperty`，聚合插入时写入，更新 SQL 排除该列 |
| `updatedAt` | `updated_at` | `TIMESTAMP(6)` | `@LastModifiedDate`，聚合插入和更新时自动写入 |

`BaseDO.isNew()` 以 `id == null || createdAt == null` 判断新记录，使预分配 ID 的聚合走插入并写入创建时间；加载或已写入的记录走更新并保留创建时间。手写 SQL 不经过审计回调，必须显式设置 `created_at`/`updated_at`，业务时间字段始终显式赋值。

预分配 ID 且预填 createdAt 的历史记录会被 isNew 判为已有记录。确需导入时使用 JdbcAggregateTemplate.insert 并保留原创建时间。更新已有记录应先加载聚合，避免丢失创建时间。仅插入列约束保护数据库中的值，调用方修改过的对象需重新读取才能取得库中原值。多时钟宿主为共享 Clock 指定 @Primary，租约时钟独立注入。JdbcAuditingIT 覆盖单笔、批量、显式导入、多时钟及手写 SQL。

## 事务

`TransactionGuard` 的单参数 `requireWritable` 只检查当前线程存在活动且非只读的事务。带 `NamedParameterJdbcTemplate` 的重载还要求数据源绑定到该事务。所有检查均只读事务状态，不创建、挂起或提交事务。要求严格只读时，调用方另行校验只读标志。

宿主按模块配置 Repository 扫描。两种访问路径共用 DataSource 和 Spring JDBC 事务管理器。Spring Data JDBC 聚合写入由自动审计维护创建和更新时间，业务 Gateway 显式设置 ID 和业务时间；手写 SQL 显式维护审计时间和业务时间。条件更新保持原子 SQL 和影响行数检查，不以自动审计替代。需要逻辑删除的表声明自己的业务状态和 SQL 条件。

## 固定 schema 与迁移归属

`FixedSchemaEnvironmentPostProcessor` 对齐连接池的 schema，拒绝不一致的显式 schema 和可改变连接初始状态的配置。`FixedSchemaVerifier` 在 Worker 等后台执行器开始前验证连接目标。PostgreSQL 验证 `current_schema()` 和完整 `search_path`，MySQL 验证 `DATABASE()`。请求和后台任务共用固定数据源，部署身份与连接目标分别配置。

数据库角色负责实际访问边界。迁移与运行账号按部署分权，跨 schema 权限需在目标数据库验收。非关系存储按部署配置自己的命名空间。

Spring Boot 创建 Flyway、解析 `{vendor}` 并应用 `spring.flyway.*`。LoadUp 的自定义器将固定 schema 应用于 `defaultSchema` 和 `schemas`，并将默认扫描位置收窄到 `classpath:db/migration/common`。应用选择明确的迁移位置，每个应用的所选脚本共享一个历史记录。脚本使用当前 schema 下的未限定表名。开发期结构变更直接更新初始化脚本。

## JDBC 方言

`JdbcDialect` 从业务实际使用的连接读取数据库产品名。Sequence、Task 和 GlobalUnique 在创建持久化实现时解析方言，再由各组件选择自己的 SQL。
生成空库 DDL 时，调用者显式传入目标方言即可，无需建立数据库连接。

## 序列分配

`BusinessIdGenerator` 在 Sequence 可用时提供默认应用 ID。Sequence 通过 Spring JDBC 以独立的 `REQUIRES_NEW` 事务预留区间，按 schema 内唯一 `scope_key` 更新分配上界，业务回滚后号码仍然有效。号段表自身的代理主键使用独立的 `RandomIdGenerator`，以便初始化业务 ID 的序列。

分配器启动时从数据源识别方言。PostgreSQL 用 `ON CONFLICT (scope_key) DO NOTHING`，MySQL 用 InnoDB 的 `ON DUPLICATE KEY UPDATE` 锁定已存在的记录并保留原值。两种数据库随后都按作用域执行 `SELECT … FOR UPDATE`、校验原始上限并推进已分配上界。版本化迁移位于 `db/migration/framework/<方言>/sequence`，使用 `${sequenceTablePrefix}` 声明表名、索引和约束；`db/sequence/<方言>/schema.sql` 保留为编程建表模板，并与迁移保持一致。MySQL 的作用域键使用区分大小写的 ASCII 排序规则。

分配器从 `SequenceProperties` 取得经过校验的表名，所有写入和行锁查询共用该表名。
`SequenceSchema` 从迁移连接识别方言，使用相同配置生成表、索引和约束名。模板使用默认表名，部署应用管理各自的 Flyway 版本。

每个作用域持有一个活跃区间和最多一个备用区间，剩余 20% 时开始预取。热路径用原子操作领取号段中的号码，并发冷启动共享一次分配。初始化和死锁等短暂故障在新事务中有限重试并加入抖动。预取失败保留当前区间，失败冷却抑制重复分配请求。队列拒绝、超时、容量耗尽、最大值不一致和作用域接纳失败通过带 `DatabaseResultCodeEnum` 的 `CommonException` 报告。

作用域达到上限时可清理过往日期的缓存。未用号段丢弃，已在运行的分配可能提交但对新的缓存条目不可见。常驻与当前日期作用域保留，超出的请求返回错误。关闭应用会停止预取并结束未完成的等待。

[接入、配置与业务 ID 格式](README.md)
