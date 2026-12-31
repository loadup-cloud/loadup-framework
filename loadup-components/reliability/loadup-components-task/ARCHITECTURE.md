# Task 架构

单一 jar、单一 TaskTemplate/TaskHandler 接口、单一任务主表。消息载荷与执行时间是任务属性，不设旧组件模式或双状态机。

## 提交、执行与确认

```mermaid
sequenceDiagram
    participant App as 业务服务
    participant DB as PostgreSQL
    participant Worker as Task Worker
    participant Handler as Task Handler
    App->>DB: 同事务写入业务记录与待执行任务
    Worker->>DB: 每轮扫描独立限量恢复耗尽的过期租约
    Worker->>DB: 执行线程空闲后短事务领取并设置 token 与租约
    DB-->>Worker: 返回已提交的任务快照
    Worker->>Handler: 在领取事务之外执行
    alt 执行成功
        Worker->>DB: 按 token 与有效租约确认删除
    else 执行失败
        Worker->>DB: 条件更新下次时间或标记 FAILED
    end
```

业务事务：业务写入 + submit，同步提交或回滚。
扫描时在独立事务内按租约到期时间和 ID 用 SKIP LOCKED 锁定可处理类型中已耗尽次数的过期任务，合计最多 batch-size 条。按锁定 ID 更新为 FAILED 并检查行数，空批次不写库。
领取事务用 SKIP LOCKED 选择一条到期任务或仍可重试的过期任务，生成新 token、递增 attempts、设置租约。PostgreSQL 通过 UPDATE RETURNING 获取快照，MySQL 在同一事务内更新并回读。
事务外：调用 Handler。
确认事务：按 id、RUNNING、token 和有效租约条件删除或延后。

TaskDispatcher 挂起调用方事务；领取、确认与人工操作使用独立短事务。数据库时间决定就绪、租约与重试，避免节点时钟差。按空闲执行容量逐条领取，不预领整批。任务行只保留下次执行时间与提交时的尝试上限。领取和失败时读取类型配置，分别计算租约截止时间和重试时间。业务截止时间仍由业务表维护。

失败确认读取任务行保存的尝试上限。尚有剩余次数时，按任务类型选择退避适配器，以本次领取的尝试序号计算延迟。支持固定间隔、指数退避、线性退避、斐波那契退避和指定间隔序列。
确认 SQL 将延迟加到数据库当前时间并写入 `next_execute_at`。配置变更影响之后计算的延迟，已经写入的执行时间按原值调度。

PENDING → RUNNING → 成功确认后删除；异常返回 PENDING 或耗尽进入 FAILED。过期 RUNNING 可重领或进入 FAILED。取消清空 token；改期和人工重试清零 attempts。旧执行者不能回写新状态，但可能仍产生外部副作用，业务幂等依然必要。

数据库对 `(task_type, biz_id)` 建立唯一约束。同一业务下的独立投递或下一代任务使用不同 bizId。任务 payload、type 和业务 ID 在登记后保持不变。重复提交不会重置队列时间，主动改期通过 reschedule。去重只覆盖仍在队列表中的记录。成功删除后，由业务结果或唯一约束提供长效幂等。

完成后查询从业务状态读取结果。应用可以从已提交的业务结果推导完成，任务尝试次数随队列行一起删除。

本地 TaskWorker 是默认触发入口，启动立即扫描，随后按最近领取活动选择正常或空闲间隔。选择 Scheduler 后，本地 Worker 停止，由已有 binder 按 Cron 唤醒同一个 Dispatcher。
两个入口默认每分钟扫描。Dispatcher 根据本地 Handler 生成类型白名单，task-type 只能缩小范围；白名单为空不扫描。
自动触发不等待业务执行，手动 execute 等待本次启动的批次。同类型的并行槽位独立释放，每轮按空闲槽位补充执行者，新启动的线程共享本轮领取上限。自动扫描预算为 batch-size × max-batches-per-poll，手动执行预算为 batch-size。空领取只停止当前槽位的续领，续领沿用原有队尾让出机制。
Dispatcher 将每种类型固定路由到共享池（默认 4 个平台线程）或该类型的专用池。各池队列独立有界。同类型默认串行，显式允许并发时，单类型池可使用全部线程，多类型池每种最多使用一半线程（向下取整，至少 1 个）。
每完成一条投递后，剩余工作重新排到队尾。队列只保存领取请求，工作线程获得执行机会后才领取数据库记录。停止时中断执行线程，丢弃未领取的请求。
专用池隔离线程与排队等待。各池仍共用扫描入口、数据库和下游连接资源。需要硬隔离时按 task-type 拆分执行实例，外部调用仍需设置超时并保证幂等。

Scheduler 只负责触发；提交、领取和确认的接口不依赖 Scheduler binder、PowerJob、ORM 或消息中间件。同一 JDBC 实现根据配置加载 PostgreSQL 或 MySQL 语句。表前缀通过白名单校验，其余数据均通过 JDBC 参数绑定。测试源码与静态审阅不代表实际数据库故障恢复验收。

GuardedTaskHandler 在执行期间接收 TaskLeaseGuard。每次业务写事务先调用 guard.lock()，使用同一数据源锁定当前队列行并检查令牌和数据库时钟。令牌不公开，校验失败回滚。本机制不提供自动续租。
手动 claim 调用方可在自己的同数据源可写事务中直接调用 `JdbcTaskRepository.requireOwner(Claim)` 复用同一 lease 校验，令牌或租约失效时抛异常；常规业务仍应使用 GuardedTaskHandler。

领取时，task_ready 按类型定位到期待处理任务，task_reclaim 按类型定位租约过期任务，task_lease 支持跨类型过期扫描。两类候选统一按 next_execute_at、id 排序。PostgreSQL 用语句开始时间筛选候选，写入和验权仍读取实时数据库时钟。MySQL 直接按 task_type 列的 utf8mb4_0900_bin 排序规则做区分大小写的匹配。

`TaskExecution.requireLeaseBudget` 只按传入的时间计算预算，保留亚毫秒精度。它不读取时钟、不验证所有权、不续租。业务方仍要核对当前领取记录，在写入前按原有令牌和数据库时钟校验租约。

## 观测

按 `pool` 标签（`shared` 或 `dedicated.<任务类型>`）查看 `loadup.task.pool.active` 活跃线程数和 `loadup.task.pool.queued` 排队请求数。`loadup.task.pool.wait` 记录请求入队到开始执行的时间，包含未领到记录的轮询。队列长度不代表数据库积压量。

`TaskAutoConfiguration` 在共享 `MeterRegistry` 上注册全局积压与失败计数、最老 pending 年龄，并为已注册的每个任务类型注册
`loadup.task.type.*` 且携带 `task_type` 标签的对应指标。指标只读任务表，不改变领取、重试或租约语义。

## 任务传播

提交时用 Micrometer PRODUCER 注入 W3C traceparent。现有 trace_id 列宽 64，足以容纳 55 字符的版本 00 载体。只写这一项，不存 baggage、令牌或请求头。TaskExecution.traceId() 始终返回解析后的标识。领取时在数据库锁内取原载体，Observability 的 ExecutionTracingHandler 为每次尝试建立独立 CONSUMER 根 Span，使用 Span Link 链接该任务的发布 Span，处理、结果持久化、失败告警和摘要在该作用域内完成，退出恢复原 MDC。新任务不会因为重试而覆盖首次提交的链接目标。

旧数据只有裸 TraceId 时保留 originTraceId 供检索，缺少父 Span 时不伪造父子关系。无可用传播器时仍可执行任务。跨线程与跨进程完整关联需部署端启用 Micrometer Tracing 及 W3C 传播。
