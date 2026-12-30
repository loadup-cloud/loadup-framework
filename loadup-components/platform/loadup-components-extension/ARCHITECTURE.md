# LoadUp Components Extension 架构

## 模块依赖

```mermaid
flowchart LR
  Host["Spring Boot 宿主"] --> Boot["extension-spring-boot"]
  Boot --> Core["extension-core"]
  Boot --> API["extension-api"]
  Core --> API
  Business["业务扩展与调用方"] --> API
```

| 模块 | 职责 |
|---|---|
| `extension-api` | 扩展点、注册注解、场景值、Provider 和执行接口。可放在不依赖 Spring 的业务契约工件中。 |
| `extension-core` | 按扩展点与业务编码维护注册快照，匹配候选并调用实现，提供当前场景的绑定和读取。 |
| `extension-spring-boot` | 创建默认执行器、从根应用上下文发现扩展，并通过 AOP 为业务调用绑定场景。 |

## 注册、匹配与执行

Spring 适配器从目标类读取 `@Extension` 和扩展接口，把容器交付的代理实例注册到 Core。这样继承扩展接口的实现可被发现，执行时继续经过 Spring 切面。
`ExtensionProvider` 则以自己声明的扩展点注册。Registry 先构建整个快照，再替换当前索引，子上下文刷新不会重复注册根上下文的实现。

单个实现按完整场景、同一用例、同一业务编码的顺序选择。匹配级别相同时，优先级数值较小的实现先执行。批量调用按完整场景或业务编码筛选，并按优先级顺序执行。找不到单个实现时抛出 `ExtensionNotFoundException`，批量查询返回空结果。

## 场景作用域

Spring 拦截器优先使用方法注解中显式指定的业务身份，否则从参数中的 `BizIdentity` 解析。解析成功时在当前调用内绑定场景，并在退出时恢复上一层绑定。Core 支持传递场景值直接调用，也支持从当前调用读取场景。

## 工件边界与实现

### loadup-components-extension-api 实现

公开契约及场景值位于 `api`，声明式注册与提供方 SPI 分别位于 `annotation` 和 `spi`。API 依赖共享错误码契约。

### loadup-components-extension-core 实现

Core 负责构建按扩展点和业务编码组织的不可变索引，以及匹配、优先级和执行。宿主负责提供已构造且可调用的扩展实例。

### loadup-components-extension-spring-boot 实现

自动配置创建 Core Registry 和执行器，根上下文刷新时一次注册代理 Bean，方法切面管理场景的绑定和恢复。
