# LoadUp Task

单一持久化任务模块。事务内提交工作，提交后立即或按计划执行；消息投递、业务截止时间和恢复轮询共享一张队列表与一套执行引擎。

## 接入

引入 `io.github.loadup-cloud:loadup-components-task`，在应用迁移中创建任务表。任务及操作记录的主键由 `IdGenerator` 分配。使用默认 `BusinessIdGenerator` 时，在同一 schema 中按 [Database 组件说明](../../data/loadup-components-database/README.md#业务-id-与序列) 创建号段表。业务写入与任务提交必须使用同一 DataSource、同一 Spring JDBC 事务管理器。

```java
@Transactional
public void accept() {
    orders.save(order);
    tasks.submit(TaskSubmission.immediate("order.notify", deliveryId, frozenPayload));
    tasks.submit(TaskSubmission.scheduled("order.expire", order.id(), order.dueAt()));
}
```

`TaskSubmission` 的完整字段是 taskType、bizId、payload、executeAt。executeAt 为空表示尽快执行。payload 可以为空，最大 1
MiB，不应包含凭证。业务需要版本时由业务载荷或任务类型表达。队列统一按 `(taskType, bizId)` 去重。bizId 标识本次工作。多代任务可使用业务
ID 加代数，事件投递可使用投递 ID。同一业务的不同工作应使用不同的 bizId。

```java
@Component
public class ExpireHandler implements TaskHandler {
    public String taskType() { return "order.expire"; }
    public void handle(TaskExecution task) {
        orders.closeIfUnpaidAndExpired(task.bizId());
    }
}
```

Handler 在领取事务提交后执行；自行调用业务事务并检查业务状态，外部调用设置超时。正常返回表示成功，异常触发技术重试。业务仍未完成时登记下一代任务，不把下一轮业务轮询视为本次技术失败。

外部调用前可用 `TaskExecution.requireLeaseBudget(now, leaseUntil, reserve, errorCode)` 计算可用时长。传入已核验的租约截止时间和非负提交预留。剩余租约小于或等于预留时抛出指定错误码，调用方决定后续处理。

## 观测

启用 Micrometer 时暴露全局 `loadup.task.pending`、`loadup.task.failed`、`loadup.task.oldest.age`，并为每个已注册
`TaskHandler.taskType()` 暴露带 `task_type` 标签的 `loadup.task.type.pending`、`loadup.task.type.failed`、
`loadup.task.type.oldest.age`。pending 统计 `PENDING` 与 `RUNNING`，oldest.age 以秒返回最早 pending 任务的已等待时间，
供各投递与投影任务按类型配置积压告警。

## 配置

```yaml
loadup:
  task:
    enabled: true
    table-prefix: loadup_
    worker-enabled: true
    worker-threads: 4
    trigger: local
    poll-interval: PT1M
    max-batches-per-poll: 1
    batch-size: 10
    max-attempts: 8
    lease: PT2M
    retry-delay: PT5S
    types:
      "[order.expire]":
        dedicated-threads: 1
        max-attempts: 5
        lease: PT5M
        backoff: fixed
        retry-delay: PT1M
      "[order.notify]":
        backoff: exponential
        retry-delay: 10s
      "[order.refresh]":
        backoff: linear
        retry-delay: 5s
      "[order.recover]":
        backoff: fibonacci
        retry-delay: 5s
      "[order.sync]":
        backoff: sequence
        retry-intervals: [5s, 30s, 2m]
```

`types` 的键对应 `TaskHandler.taskType()`，含点的类型用 `"[order.expire]"` 保留完整键名。各类型可覆盖
`max-attempts`（含首次执行，默认 8）和 `lease`（默认 2 分钟）。省略 `backoff` 时使用指数退避，基础间隔继承全局
`retry-delay`（默认 5 秒）。

| `backoff` | 间隔配置 | 失败后的间隔 |
|---|---|---|
| `fixed` | `retry-delay`，可继承全局值 | 每次等待相同时间 |
| `exponential` | `retry-delay`，可继承全局值 | 首次等待基础间隔，随后翻倍，指数最高为 20，最终间隔最多 24 小时 |
| `linear` | `retry-delay`，可继承全局值 | 基础间隔乘以本次尝试序号，依次为 1、2、3、4 倍，最多 24 小时 |
| `fibonacci` | `retry-delay`，可继承全局值 | 基础间隔依次乘以 1、1、2、3、5、8 等斐波那契数，最多 24 小时 |
| `sequence` | 非空 `retry-intervals` | 首次失败取第一项，后续依次取值，用完后沿用最后一项 |

间隔有效范围为 1 毫秒到 24 小时。序列策略使用 `retry-intervals`，其余策略使用 `retry-delay`。
原类型配置中的 `exponential: false` 改为 `backoff: fixed`，`exponential: true` 改为 `backoff: exponential`。

Task 从 JDBC 连接元数据识别 PostgreSQL 或 MySQL。MySQL 使用 8.0.17 及以上版本和 InnoDB。运行时查询集中在 `TaskSql.Query`。

`table-prefix` 默认是 `loadup_`，应用于 `task` 和 `task_operation`。前缀可留空，非空时以小写字母开头，只含小写字母、数字和下划线，最多
49 个字符。Framework 提供版本化迁移 `db/migration/framework/{postgresql,mysql}/task/V20260101000001__create_task.sql`，
表名和索引名使用 `${taskTablePrefix}` 占位符。应用把对应方言目录加入 `spring.flyway.locations`，并用 Flyway placeholder 绑定运行时前缀：

```yaml
spring:
  flyway:
    locations:
      - classpath:db/migration/framework/postgresql/task
    placeholders:
      taskTablePrefix: ${loadup.task.table-prefix:loadup_}
```

使用版本化迁移时不再复制 `db/task/**/schema.sql`。需要编程建表的测试或工具可继续使用 `TaskSchema.initialScript`：

```java
ScriptUtils.executeSqlScript(connection, TaskSchema.initialScript(taskProperties));
```

该入口读取对应方言的 `db/task/pg/schema.sql` 或 `db/task/mysql/schema.sql`，为表和索引应用同一前缀。例如 `ops_` 会生成
`ops_task` 和 `ops_task_operation`。占位符值必须与 `loadup.task.table-prefix` 指向同一配置项。已有库更换前缀时，应通过新的版本化迁移重命名已有表及索引。

`trigger` 默认使用 `local`，启动后立即扫描一次，之后按 `poll-interval` 等待，默认 1 分钟。可选 `idle-poll-interval` 用于上一个扫描间隔内未领取到任务时延长等待，实际等待不短于正常间隔。选择 `scheduler` 后由 Scheduler 唤醒同一个 Dispatcher。
自动扫描完成过期恢复并提交各类型的执行请求后即返回。正在执行的类型跳过本轮，其他类型可继续接收任务。
自动触发的每种类型每轮最多连续处理 `max-batches-per-poll` 批（1–10，默认 1），手动 `execute()` 仍只处理一批。每个类型每批最多领取 `batch-size` 条（默认 10），没有就绪任务时提前结束。领取发生在执行线程空闲后，排队等待期间不占用租约。

使用 Scheduler 时，应用需引入一个 Scheduler binder（Local 或 PowerJob）。例如：

```yaml
loadup:
  task:
    trigger: scheduler
  scheduler:
    binder-type: local
```

Task 自动注册 `loadup-task-scan`，每分钟触发一次，可通过 `loadup.scheduler.tasks` 中同名条目的 `cron` 覆盖。Scheduler 模式忽略
`poll-interval` 和 `idle-poll-interval`。同一部署的副本使用同一种触发方式；同一个 PowerJob App 的执行副本应使用相同的任务清单和 Handler 范围。

实例只领取本地已注册 Handler 的任务类型。`loadup.task.task-type` 可进一步缩小范围；没有可执行 Handler 时不启动扫描。
`worker-enabled: false` 关闭自动扫描，仍可登记和管理任务，也可手工调用 `TaskDispatcher.execute()`。所有后台访问使用应用固定
schema，不恢复请求身份。

共享池大小由 `worker-threads` 控制（1–64，默认 4）。每种类型的 `dedicated-threads` 默认为 0，使用共享池。
设为 1–64 后，该类型独占对应数量的平台线程，额外计入实例容量。上例中到期任务独占 1 个线程，其他类型共享 4 个。
仅为本地可执行的类型分配线程池，没有共享类型时不创建共享池。

同类型默认串行。Handler 返回 `supportsConcurrentExecution() == true` 后，单类型池可用全部线程，多类型池每种最多使用一半线程（向下取整，至少 1 个），并受每轮批量上限约束。
手工调用 `execute()` 等待本次新启动的批次完成。不同实例仍可能同时处理同类任务。可按 `task-type` 部署专用执行实例。

每轮扫描对可处理类型执行一次 `recoverExpired`，合计最多将 `batch-size` 条已耗尽次数且租约过期的记录转为 FAILED。
直接使用 `JdbcTaskRepository.claim(types)` 的手工轮询器需在每轮开始时调用 `recoverExpired(types)`。尚有剩余次数的过期任务可直接重领。

## 管理

submit 返回任务 ID；find(id) 查询完整任务，find(type,bizId) 返回最新登记项，仅供业务定位。cancel(id) 支持
PENDING/RUNNING/FAILED；reschedule(id,time) 支持 PENDING/FAILED/CANCELLED；retryFailed(id,operator,reason) 只接受
FAILED，保留任务 ID、payload 和原计划时间并记录人工操作。

提交时把初始计划写入 `next_execute_at`，同时保存 `max_attempts`。领取时按当前类型配置计算 `lease_until`。失败且还有次数时，按当前类型配置更新
`next_execute_at`；次数耗尽时进入 FAILED。状态变更更新 `updated_at`
，成功确认直接删除任务行。租约与退避以数据库时钟为准。业务截止时间由业务记录保存。应用与数据库会话应使用一致的时区。

## 能力矩阵

| 能力             | 契约                                                                                                       |
|------------------|------------------------------------------------------------------------------------------------------------|
| 事务一致性       | 登记强制加入同数据源的可写业务事务                                                                         |
| 去重             | 同一任务类型与业务 ID 返回同一任务 ID，载荷不同则冲突。重复提交保留当前执行时间，需要改期时调用 reschedule |
| 立即/定时执行    | 同一提交接口；到期后领取，不保证精确触发时刻                                                               |
| 多实例与崩溃恢复 | SKIP LOCKED + claim token + 有效租约确认                                                                   |
| 失败恢复         | 按类型选择固定间隔、指数退避、线性退避、斐波那契退避或间隔序列，支持人工重试审计、取消与改期                 |
| 完成清理         | 有效领取者成功确认后直接删除任务行                                                                         |
| 执行保证         | 至少一次，无顺序或恰好一次保证                                                                             |
| 续租、归档       | 尚未提供；Handler 必须幂等，租约覆盖正常处理时间                                                           |

查询结果包含任务 payload，应用负责授权和响应裁剪；日志及 toString 隐藏 payload。组件不提供管理
Controller。成功确认后直接删除任务，查询不再返回该行，提交去重键也随之释放。需要长效幂等的业务通过自己的唯一约束或已提交结果识别重复处理。处理成功至确认删除之间如果发生崩溃，任务仍可能重新执行。失败、取消的任务保留，供人工重试或改期；人工重试日志仍保留。

本次重构未运行构建、测试或部署验收。

GuardedTaskHandler 在执行期间接收 TaskLeaseGuard。每次业务写事务先调用 guard.lock()，使用同一数据源锁定当前队列行并检查令牌和数据库时钟。令牌不公开，校验失败回滚。本机制不提供自动续租。

## 组件日志

TaskDispatcher 每次领取执行写 task/task-digest.log，关联 eventId、taskType、attempt 和可用的 originTraceId。完成确认丢失租约记 UNKNOWN / LEASE_LOST，失败记 DELIVERY_FAILED，不能据此推断已重试。 目录、阈值及归档见 [Observability](../../platform/loadup-components-observability/README.md#组件日志)。

排障优先按 `traceId` 检索。接入 Observability 并启用 W3C 后，每次消费和重试各自创建根 Trace，通过 Span Link 指向首次发布该任务的 Span。使用 originTraceId 找到各次执行，再按各自的 traceId 展开。直接查询数据库时注意 `trace_id` 保存的是 traceparent 或历史裸 ID，应用读取使用 `TaskExecution.traceId()`。
