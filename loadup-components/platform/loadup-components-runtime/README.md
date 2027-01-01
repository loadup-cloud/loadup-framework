# LoadUp Components Runtime

应用基础能力的 Spring Boot 装配层。引入 BOM 后添加依赖：

```xml
<dependency>
    <groupId>io.github.loadup-cloud</groupId>
    <artifactId>loadup-components-runtime</artifactId>
</dependency>
```

| 能力 | 默认行为 | 覆盖方式 |
| --- | --- | --- |
| Clock | `Clock.systemDefaultZone()` | 应用提供 `Clock` Bean |
| 日志 | 启动早期设置 console/file 默认格式 | `logging.pattern.*` 优先；`loadup.log.enabled=false` 关闭默认值 |
| JSON | Boot mapper builder 复用 `JsonUtil.customize` | 应用 Jackson 配置和 customizer |
| 容器访问工具 | 自动注册 `ApplicationContextUtils` | 应用提供同类型 Bean；新代码优先构造器注入 |

日志还支持 `loadup.log.include-trace-context`、`console-pattern`、`file-pattern`。
WebMVC 和 Observability 已传递引入本模块；非 Web 应用可直接引入。

迁移：原 `loadup-commons-time` 依赖替换为本模块；Clock 自动配置位于 `io.github.loadup.components.runtime.time.autoconfigure`，
日志自动配置位于 `.logging.autoconfigure`，ApplicationContextUtils 位于 `.context`。按名称取 Bean 时优先匹配原名，缺失时尝试追加 `Impl`。持有当前引用的容器销毁后清空静态引用。
`JsonUtil` 使用自己的固定默认 mapper；需要应用自定义序列化规则的代码应注入应用 mapper。

所有应用 `*-bootstrap` 必须显式声明 runtime 依赖。Spring 管理的通用 JSON 和 Clock 消费者通过构造器或 Bean 参数注入；
缺少共享 Bean 应暴露装配错误，不在消费者中创建兜底实例。测试可显式传入测试 mapper / Clock。
严格协议校验、诊断输出、JWT 协议、Redis 内部协议和启动早期配置解析保留专用实例，以免应用定制改变协议或启动语义。

## MapStruct 共享配置

`io.github.loadup.components.runtime.mapping.LoadUpMapStructConfig` 统一 Spring component model、构造器注入以及
目标字段 ERROR / 来源字段 WARN 策略。转换器显式依赖 `loadup-components-runtime` 和 `org.mapstruct:mapstruct`，并使用
`@Mapper(config = LoadUpMapStructConfig.class)`。该接口是编译期配置，不注册为 Spring Bean，也不加入 AutoConfiguration.imports。

Runtime 将 MapStruct 标记为 optional；只使用 Clock、日志或 JSON 装配的应用不因此传递引入 MapStruct。

## 部署标识

`DeploymentAutoConfiguration` 通过 `DeploymentProperties` 读取唯一配置 `loadup.deployment.code`，装配不可变
`DeploymentIdentity`。code 匹配 `[a-z][a-z0-9-]{0,63}`，缺失或非法即启动失败，不提供默认部署、不读取请求值，也不回退到
tenant 概念。

`DeploymentIdentity` 只表达"本进程属于哪套部署"：它不包含数据库 schema、JDBC、Actor 身份或权限，也不写入
ExecutionContext/ScopedValue。WebMVC 请求校验、内部命名 HTTP 客户端和非数据库资源命名空间按需读取该常量；业务用例和
领域模型不依赖它选择数据。

## 内部 API 路径判定

`InternalApiAutoConfiguration` 注册共享的 `InternalApiPathMatcher`，供 WebMVC 与资源服务器一致判断内部服务路径。内置前缀为
`/api/internal`，宿主可通过 `loadup.internal-api.path-prefixes` 追加不以 `/api/internal` 开头的内部路由：

```yaml
loadup:
  internal-api:
    path-prefixes:
      - /api/orders/operations
```

前缀按路径段匹配（去除末尾 `/`，跳过空项），并按完整 context path 前缀剥离后比较；非法前缀（不以 `/` 开头、包含 `//`、
`..` 或首尾空白）启动失败。该方法只识别路径，不改变认证、权限或协议标记。

## 调用截止时间上下文

`io.github.loadup.components.runtime.deadline.DeadlineContext` 用 JDK 25 ScopedValue 绑定基于 `System.nanoTime()` 的单调
截止时间，供 HTTP 客户端和服务端过滤器共享。头名为 `X-Loadup-Deadline-Ms`，值限定为 1 至 86400000 毫秒正整数。
嵌套调用取最早截止时间，返回或异常后自动恢复；预算耗尽的剩余毫秒为 0。该类型不是业务身份或租户上下文。

