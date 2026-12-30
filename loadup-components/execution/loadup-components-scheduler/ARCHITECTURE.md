# Scheduler 架构

## 注册与触发

```mermaid
flowchart LR
    Config["Cron 配置"] --> Template["SchedulerTemplate"]
    Beans["ScheduledTask Bean"] --> Template
    Template --> Binder["本地或 PowerJob Provider"]
    Binder -->|按任务名回调| Template
    Template --> Scanner["业务扫描器"]
```

Scheduler API 绑定并校验全部任务定义，`SchedulerTemplate` 管理任务分派和生命周期。自动触发限定在配置的任务名中，手动触发可使用任意已注册的任务。同一
JVM 的同名任务重叠时跳过本次触发，处理失败后释放执行标记。业务异常由 binder 接收。

Local binder 注册并取消 Spring Cron 触发器。PowerJob binder 通过原生 Client 同步持久化任务，通过 Worker
回调统一分派入口。工作流、分片和实例管理继续使用 PowerJob 原生 SDK。

新增阿里云、AWS 等平台时，独立模块按 `loadup.scheduler.binder-type` 装配一个 `SchedulerProvider`，并声明
`@AutoConfiguration(before = SchedulerAutoConfiguration.class)`。Provider 接收标准任务定义和按名称分派的回调，负责转换
Cron、校验平台支持的频率和管理平台任务生命周期。接收平台触发的方式与身份校验由 binder 实现。

## 工件边界与实现

### loadup-components-scheduler-api 实现

`ScheduledTask` 定义名称和业务执行逻辑。`TaskSchedule` 定义任务名与六字段 Cron，供 binder 消费。
`SchedulerTemplate` 匹配配置和任务 Bean，校验完整任务列表后再启动 binder，并负责同名任务的 JVM 内重叠抑制。

### loadup-components-scheduler-binder-local 实现

`LocalSchedulerProvider` 使用独立的 Spring `ThreadPoolTaskScheduler`，为每个配置项注册 `CronTrigger`。触发时按任务名回调
`SchedulerTemplate`。
单个任务失败会记录任务名和异常类型。停止或注册失败时取消已建立的触发器并关闭任务线程池。

### loadup-components-scheduler-binder-powerjob 实现

`PowerJobSchedulerProvider` 使用管理 Client 同步任务清单。定义以 PowerJob App、管理标记和任务名识别，使用原生 jobId 更新现有定义。配置缺失的已管理任务通过停用保留历史。SDK 调用失败时应用启动失败。若之前部分定义已成功写入，下次启动从当前定义继续同步。

`loadupSchedulerProcessor` 是 Spring 管理的 `BasicProcessor`。它将原生 jobParams 中的任务名交给统一分派回调，执行异常交给 Worker 记录。默认单实例并发、平台任务和实例重试均为零。应用关闭时解除本地分派绑定。

原生 Worker 由官方 Starter 装配。选中其他 binder 时跳过 Worker 和管理 Client 的自动配置。PowerJob Processor 切面保留原生执行上下文和 Micrometer Observation。
