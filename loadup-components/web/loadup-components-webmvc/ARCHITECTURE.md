# LoadUp Web MVC 架构

WebMVC 通过 commons-error 的 `TechnicalResultCode` 识别依赖故障，无需在生产代码中依赖 HTTP 客户端。

## 职责与边界

`ApiPathMatcher.resolve` 优先识别原生协议，再判断内部标记和路径，最后区分普通 Web API 和其他路径。容器错误处理对一次分派只分类一次。

提供 Spring MVC 响应、可配置 HTTP 响应头策略、错误处理和可选 HTTP 入口兜底策略的独立模块。

## Maven 依赖边界

直接依赖的框架模块：

- `loadup-commons-dto`
- `loadup-commons-util`
- `loadup-commons-json`
- `loadup-components-observability`

直接依赖的外部坐标（不含测试与 provided scope）：

- `org.springframework.boot:spring-boot-starter-webmvc`
- `org.springframework.security:spring-security-config`、`org.springframework.security:spring-security-web`（可选兜底策略）

## 实现入口

主要入口文件：

- [`LoadUpWebMvcAutoConfiguration`](src/main/java/io/github/loadup/components/webmvc/autoconfigure/LoadUpWebMvcAutoConfiguration.java)
- [`ResponseHeaderWebAutoConfiguration`](src/main/java/io/github/loadup/components/webmvc/autoconfigure/ResponseHeaderWebAutoConfiguration.java)
- [`ResponseHeaderFilter`](src/main/java/io/github/loadup/components/webmvc/ResponseHeaderFilter.java)
- [`ResponseHeaderProperties`](src/main/java/io/github/loadup/components/webmvc/ResponseHeaderProperties.java)
- [`ApiErrorController`](src/main/java/io/github/loadup/components/webmvc/ApiErrorController.java)
- [`InternalExceptionHandler`](src/main/java/io/github/loadup/components/webmvc/InternalExceptionHandler.java)

## 分层与调用路径

```text
Servlet 请求 → Spring MVC Controller（显式 IResponse） → ApiResponseAdvice → result/data JSON
             ↘ /error 转发       → ApiErrorController → result/data JSON
Boot HTTP Observation → traceId 响应头；ApiResponseAdvice → 业务结果计数
Boot ObjectMapper ← JsonMapperBuilderCustomizer ← JsonUtil 日期规则
DTO / JsonUtil   ← SmartInitializingSingleton   ← Boot ObjectMapper
```

`ApiPathMatcher` 区分 Web `/api/**`、内部 `/api/internal/**`、共享配置 `loadup.internal-api.path-prefixes` 与
`@ProtocolResponse`、`@InternalApi` 处理器（考虑 Servlet context path），并在错误分派时保留协议判断。内部路径委托 runtime
的 `InternalApiPathMatcher`，与 Resource Server 使用同一 Bean，避免过滤链和 MVC 的错误状态或信封不一致。协议入口优先于内部入口；
Web 信封处理、`ApiExceptionHandler` 和 Web 错误映射都排除内部路径，内部协议由 `InternalExceptionHandler` 与
`ApiErrorController` 输出 `ServiceResult`。

`LoadUpWebMvcAutoConfiguration` 使用 `WebMvcConfigurer#configurePathMatch` 为 `io.github.loadup.modules` 下的 Controller
统一添加 `/api`。各业务模块只声明相对路径；文档、Actuator、错误 Controller 和消费工程自有包不在匹配范围内。
`ApiResponseAdvice` 仅处理显式 `IResponse` 信封，为其设置 HTTP 200 并记录业务结果计数，不包装裸业务对象；字节和协议响应不进入信封处理。`ApiErrorController` 接管错误路径，
将 Web 业务 API 的 400/401/403/404 等状态映射到 HTTP 200 的 `FailureResponse`；内部路径保留 401/403/413/5xx
HTTP 状态并输出 `ServiceResult`，其他错误映射 HTTP 200 失败态；非 API 请求保留原 HTTP 状态。业务 Java 接口返回 DTO 或
抛 CommonException，Web Controller 包装为 IResponse，内部 Controller 包装为 ServiceResult，两层传输信封都不进入业务层。

## 设计边界

身份认证和业务权限由安全组件或应用负责。Resource Server 的过滤器对 Web `/api/**` 使用 HTTP 200 的 `FailureResponse`，
对内部 `/api/internal/**` 及 `loadup.internal-api.path-prefixes` 匹配路径保留 HTTP 401/403 并写出 `ServiceResult`
认证/权限失败。
可选的 WebMVC 兜底链由应用显式启用，处理更高优先级安全链未匹配的请求，按应用配置放行指定 GET 路径。
自动配置声明在 Boot 错误自动配置之前，并在已有 `ErrorController` 时退让，避免 `/error` 重复映射。

## 装配规则

- [`LoadUpWebMvcAutoConfiguration`](src/main/java/io/github/loadup/components/webmvc/autoconfigure/LoadUpWebMvcAutoConfiguration.java)
  是自动配置入口。
    - `@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)`
    - `@ConditionalOnMissingBean(ApiResponseAdvice.class)`
    - `@ConditionalOnMissingBean(ErrorController.class)`

- [`ResponseHeaderWebAutoConfiguration`](src/main/java/io/github/loadup/components/webmvc/autoconfigure/ResponseHeaderWebAutoConfiguration.java)
  仅在 Servlet 应用注册 `ResponseHeaderFilter`，绑定 `loadup.webmvc.response-headers`；未配置规则时不写入任何响应头。

集成方式与配置示例见 [README.md](README.md)。

## Jackson 3 响应脱敏

```text
Boot JsonMapper ──rebuild + private module──> ApiMaskingJson
                                               ↓
ServerHttpMessageConvertersCustomizer(order=100) → MVC JacksonJsonHttpMessageConverter
Controller（显式 IResponse） → ApiResponseAdvice（计数/HTTP 200） → @Masked property serializer → JSON
全局 JsonUtil / DTO / RestClient / 缓存 → 原 Boot Mapper
```

`ApiMaskingJson` 是普通包装 Bean，内部 Mapper 与 SimpleModule 均不作为 Bean 注册；否则 Boot 会把模块装配到全局 JSON
和出站调用。服务端转换器也不注册为全局 Bean，而由服务器专用 customizer 安装。Jackson 3 `ValueSerializerModifier` 为带注解的
String 属性安装 serializer；不通过 JSON tree 重写数据，因此保留 JsonView 与其他 MVC 序列化提示。

MVC 输入使用同一转换器，但模块只修改 serializer，反序列化不变。二进制、手工拼接
JSON 和 Map 内无注解的值不在自动处理范围。没有 KMS RPC、权限 ThreadLocal 或原对象突变。

错误注解直接使序列化失败；不得捕获后返回原 DTO 明文。`ApiMaskingJsonTest`、`ApiMaskingMvcTest` 覆盖隔离、嵌套与显式信封响应、输入原值、JsonView
和错误声明。

## 业务执行上下文生命周期

`ExecutionContextFilter` 在 Boot HTTP Observation 之后、Security 之前通过 ServiceTemplate 绑定不可变 ExecutionContext，作用域由
JDK 25 ScopedValue 自动结束；Servlet 重新分派通过 `ExecutionContext.class.getName()` 请求属性恢复显式绑定。可信租户适配器使用相同属性并包裹自己的
FilterChain；临时覆盖不回写父请求。嵌套 error 分派沿用当前作用域。业务数据不会写到 MDC、响应或指标中；Filter 不承担认证、授权或租户解析。

## 失败响应契约

Web 普通业务 Controller 直接返回 `SuccessResponse`/`PageResponse`，不写 try-catch；异常由 `ApiExceptionHandler` 统一处理。`/api`
下的 CommonException 保留 ResultCode 并直接返回 HTTP 200 的 `FailureResponse<Void>`；输入绑定和 Validation 错误返回
PARAM_ILLEGAL，未知异常返回 SYS_ERROR。异常日志只记录类型，不记录可能携带请求明文的消息或异常链。Spring Security
异常交回认证/鉴权过滤器，非 API 协议端点保留原协议行为。HTTP 413 超限保留非 200 状态，Web 响应为 `FailureResponse`。

内部服务 Controller 在类上标注 `@InternalApi`，直接返回 `ServiceResult` 或 `ServiceResult<PageDTO<T>>`，不写 try-catch。
`InternalExceptionHandler` 以最高优先级处理内部入口：CommonException 的业务失败返回 HTTP 200 的 `ServiceResult` 失败态，
技术故障和 `SYS_ERROR` 返回 HTTP 500，参数绑定、Validation 与报文读取错误返回 HTTP 200 `PARAM_ILLEGAL`，未知异常返回 HTTP 500
`SYS_ERROR`；Spring Security 异常继续交回安全过滤链。内部请求超过大小限制返回 HTTP 413 + `ServiceResult` PARAM_ILLEGAL。
`ApiErrorController` 接管容器错误时，内部路径的 400/405/415 映射 `PARAM_ILLEGAL`（HTTP 200），404 映射 `NOT_FOUND`
（HTTP 200），401/403 保留 HTTP 状态并返回 UNAUTHENTICATED/ACCESS_DENIED，其他 5xx 保留 HTTP 状态并返回 `SYS_ERROR`；
Web 路径继续映射 HTTP 200 的 FailureResponse。Resource Server 认证失败对 `/api/internal/**` 返回 HTTP 401/403 的
`ServiceResult`，对 Web `/api/**` 保持 HTTP 200 的 `FailureResponse`。

内部 Advice 选择依赖类级 `@InternalApi`，同一 Controller 混合 Web 与内部接口时必须拆分；方法级 `@InternalApi` 只参与协议识别。
业务拒绝、远端系统故障、传输/通信失败和协议/解码失败由服务调用方分别处理；超时或未收到响应表示结果未知，不能被转换为普通业务失败。

## 响应头策略

`ResponseHeaderFilter` 以 `Ordered.HIGHEST_PRECEDENCE + 4` 注册到 `/*`，支持 REQUEST/ASYNC/ERROR 分派。它在 Spring Security
默认过滤链（-100）之前按宿主配置的 Ant 路径规则写入响应头，ERROR 分派使用 `ERROR_REQUEST_URI` 还原业务路径，因此成功响应、
异常响应和匹配路径的认证失败响应都能带上配置值。`ResponseHeaderProperties` 启动时校验路径、header 名和值，按规则声明顺序覆盖同名头；
规则为空时保持响应头不变，不影响其他宿主或静态资源。

`ResponseHeaderWebAutoConfigurationTest` 覆盖绑定、过滤器顺序、分派类型、空规则和非 Servlet 环境；`ResponseHeaderFilterTest`
覆盖路径匹配、context path、错误分派、规则覆盖以及 Spring Security `HeaderWriterFilter` 不会替换已配置的 `Cache-Control` 和
`Referrer-Policy`。注意该过滤器只设置需要显式控制的头，不替代 Spring Security 的其余安全响应头。

## 内部请求大小限制

SDK 默认不启用；需要时显式配置：

```yaml
loadup:
  webmvc:
    request-body:
      path-prefix: /api/internal/
      max-size: 1MB
```

max-size 为正整数字节大小，必须小于 Integer.MAX_VALUE；path-prefix 是以 / 开始、结束的目录前缀。
RequestBodyLimitAdvice 在认证过滤器之后、MVC 请求转换之前对已匹配路由执行限制，包含 context path 或编码拼写时仍按 MVC
映射判断。
先检查声明长度，再最多读取 limit + 1 字节，完整检查未知长度、虚假长度与 JSON 尾随空白后才交给消息转换器。
以 UTF-8 等实际传输字节计数，不按字符数；有界缓存会增加每个并发请求的内存，应用仍需约束并发、连接池和网络读取时间。

超限是传输拒绝：HTTP 413，Web 入口为 `FailureResponse` PARAM_ILLEGAL，`@InternalApi` 入口为 `ServiceResult` PARAM_ILLEGAL，
不执行控制器；ApiResponseAdvice 不把 413 改为 200。
其他小报文的参数/业务错误保持原 HTTP 200，前缀外的回调、文件流与认证入口保留原协议。
这不是全站上传限制，也不代替容器、反向代理、网关的请求时间/并发/大小约束；无 @RequestBody 的直接 Servlet 流读取不在该 Advice
范围。
ConfigMap 更新不会自动更新此配置，默认重启生效。RequestBodyLimitAdviceTest 覆盖 Web 与内部入口的超限传输拒绝。

## 原生协议响应

在 Controller 类或方法上标注 @ProtocolResponse，明确该入口负责原生正文、HTTP 状态和内容类型。
ProtocolResponseInterceptor 在参数绑定/调用前记录已匹配协议入口，覆盖 direct sendError；
API 包装器和业务异常信封不处理此类请求，协议判断保留到错误分派，不把渠道 failure/非 2xx 或 JSON 原文改为成功信封。
标记只控制表示层，不修改 Resource Server、安全过滤链、签名、权限或租户来源；普通 `/api` 字符串接口同样显式返回 `SuccessResponse`。
协议入口优先于内部协议判断，即使位于 `/api/internal/**` 也保持原生响应。
未匹配到 handler 的 URI 仍按原错误入口规则处理，标记不是按路径关闭全部错误处理的配置。
ProtocolResponseTest 覆盖文本/JSON 原文、非 2xx、方法/类标记、普通 API 和错误分派。

## MVC 线程模型

组件沿用 Boot 原生 Servlet 执行模型，不创建请求线程池。消费方可用 spring.threads.virtual.enabled 试验虚拟线程，保持连接池和业务并发预算。
MvcThreadModelTest 使用独立配置名，在回环地址启动真实 Servlet 容器，分别检查平台/虚拟请求线程、并发合成身份与 ScopedValue
隔离、异常后清理。
这是线程契约测试源码，不装配业务数据库/渠道，不证明真实 JWT 或金融等价。测试未运行，默认启用决策仍需消费方压测与发布验收。

## 部署 code 入口校验

`DeploymentCodeWebAutoConfiguration` 仅在 Servlet 应用注册 `DeploymentCodeFilter`，消费 runtime 的 `DeploymentIdentity`，
不引入 database/JDBC/ORM。过滤器位于 `ExecutionContextFilter` 之后、认证与业务访问之前：REQUEST 只解析一次
`X-Tenant-Code`，ASYNC/ERROR 复用请求内判定。

- 单值、合法且等于本部署 code：继续原认证/权限/业务链。
- 缺失、空白、重复头、多值/逗号合并、非法格式：返回 400 和 `DEPLOYMENT_CODE_REQUIRED` / `DEPLOYMENT_CODE_INVALID`。
- 合法但不等于本部署 code：返回 403 和 `DEPLOYMENT_CODE_MISMATCH`，不读取业务库、不转发到其他部署。
- CORS 真实预检与显式配置的探针/静态路径豁免；豁免按应用实际路径配置（`loadup.webmvc.deployment-code.excluded-paths`），
  不用 `/actuator/**` 或 `/api/**` 泛化豁免。
- 过滤器不建立 tenant 上下文、不选择 schema、不授予身份或权限；响应沿用现有错误 envelope。

