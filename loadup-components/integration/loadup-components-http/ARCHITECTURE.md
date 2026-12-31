# HTTP 客户端架构

调用方通过 `HttpCallException.Kind` 保留本地诊断信息。收到下游 HTTP 500 时，Service Client 将其归为 `REMOTE_SYSTEM`，跳过业务错误码映射。

## 定位与技术栈

单一 jar，采用 Spring RestClient 和 Apache HttpClient 5。RestClient 保留标准接口、Boot Customizer 和 Observation；Apache
负责连接池、网络超时、SSLContext、DNS 接入及显式禁用重试。没有第二套传输 SPI 或多后端 binder。

框架组织命名操作，渠道 SDK 和协议适配仍由业务选择；组件不承担入站路由、渠道状态机或支付幂等。

## 调用流程

`invokeLocal` 将远端拒绝映射为本地 `CommonException` 并保留 cause，原样传播技术异常和已有本地异常，其他运行时异常附带原因转为 fallback。预算、凭据和事务边界由调用方控制。

```mermaid
flowchart TD
    Read["读取不可变客户端快照"] --> Target["解析操作并校验目标"]
    Target --> Bytes["生成有大小限制的请求字节"]
    Bytes --> Headers["合并允许的请求头与凭证"]
    Headers --> Sign["按需签名最终 URI 与原始字节"]
    Sign --> Deploy["为内部服务写入部署标识"]
    Deploy --> Request["通过 RestClient 发送"]
    Request --> Response["有界读取响应或复制到输出流"]
    Response --> Close["返回协议状态和头并释放资源"]
```

HTTP 状态错误与传输失败分别表达。4xx/5xx 不触发自动异常或重试，调用方检查业务协议；传输异常只保留安全分类，不暴露可能包含敏感
URL 的底层异常。

## 生命周期和配置

ConfigurationProperties 使用 record 与不可变
Map。每个命名客户端独立连接池和操作表，单次调用持有读锁直到响应处理完成。刷新串行构建全部候选客户端，再取得写锁切换；已进入调用的请求继续使用原配置，新配置不会影响半个请求。旧池在原调用完成后关闭，构建失败则关闭候选池并保留当前配置。

这是一种保守实现：刷新等待长下载完成。没有并行后台更新和复杂引用计数；若后续业务需要限制刷新等待，依据实际长连接需求再调整生命周期。调用过程不得递归刷新配置。

应用关闭时停止接收新调用并关闭所有池。SSL Bundle 和凭证管理设施由 Boot/应用负责，组件通过引用接入；证书更新需要刷新客户端，认证头由凭证
Provider 每次解析。

## 网络与安全约束

目标 origin 来源仅限可信客户端配置，操作只能使用路径模板。变量预编码，不能改变 host、scheme 或 port。每次连接 DNS
解析执行地址策略，额外预检查兼顾 IP 字面量；关闭重定向避免 Location 改变目标。该策略不是完整网络防火墙，生产仍需要出站网络隔离；显式代理必须在代理侧实施地址策略。

默认不开启私有目标和 Cookie 状态，不禁用证书链或主机名验证。客户端私钥不进入请求配置、Task
或日志。传输拥有的请求头不得由业务覆盖，认证头在业务头之后应用。

请求在发送前完成序列化和大小检查，响应根据 Content-Length
和实际读取累计值双重限制。下载以固定缓冲区复制，失败可能留下部分输出，消费工程负责临时文件提交。读超时约束等待阶段，不承诺持续返回数据的无限下载一定在固定总时间内结束。

## 观测和职责边界

Boot RestClient.Builder 被注入并 clone，保留其自动定制。默认不新增请求报文日志，指标以可信配置名称而非动态请求值作为标签。应用还需限制自定义
RestClient interceptor 及 tracing exporter 中的敏感信息采集。

HttpPoolMetrics 持有单个固定 scope 下的有限 client 指标；gauge 读取 Apache 原生 PoolStats，
MeteredConnectionManager 仅包裹 lease/get 边界，TCP connect/upgrade、释放和关闭保持原样委托。
该边界包含连接可用性校验，不仅是队列时间；与 Boot 的整个 HTTP 调用观测分开。
当前 Boot BOM 的 Apache 5.6.4 已有可选 observation 模块，但原生 lease 计时包装接口标记为 5.7，
因此不为此覆盖 BOM 或重复安装 HTTP 调用观测。参考 [Apache 池观测](https://hc.apache.org/httpcomponents-client-5.6.x/observation.html)
与 [lease 计时 API](https://hc.apache.org/httpcomponents-client-5.7.x/current/httpclient5-observation/apidocs/org/apache/hc/client5/http/observation/HttpClientObservationSupport.html)。

所有候选传输构建完成且活跃调用排空后，先注册新增客户端的指标，再切换同名客户端的池引用；计时序列在同名刷新中延续。
新增指标装配失败时回收本次已注册的指标和候选传输，旧快照不变。删除客户端与关闭模板均移除其持有的池指标。
多个模板通过固定 scope 隔离；scope/client 重复时拒绝装配，不允许第二个模板静默接管第一个模板的 gauge。
MeterRegistry 由应用共享，模板不关闭它；自定义 MeterFilter 须保留 scope/client，不应合并不同池的身份。

组件不提供重试配置，Apache 自动重试关闭；需要重试时由业务确认幂等后接入现有任务或容错能力。Task
的失败重投和外部请求的受理状态分别管理，下游已受理但响应丢失时仍可能再次发送同一业务请求。

## 签名下载路径（2026-10-28）

带 signer 的流式下载与原始 exchange 共用 execute，避免业务为了签名先缓存完整响应或另拼编码不同的 URL。
调用方可用有界输出流收紧单次大小上限；框架仍执行客户端 Content-Length/实际字节限制和响应关闭。
输出流由调用方持有，写入失败不回滚已写字节，也不关闭该流；业务来源校验与正式提交在负责层完成。
最终签名不改变固定 origin、DNS/代理约束、无自动重试/无重定向。真实签名、代理约束和失败传播需运行验收。

## 声明式应用间调用

HttpTemplate.serviceClient 提供标准接口代理；内部仍由 HttpServiceProxyFactory + RestClientAdapter 完成注解解析、URI 编码、
泛型类型和消息转换。同一 RuntimeClient 的命名操作与声明式客户端使用同一个 Apache transport，不建立第二套连接池或注册中心适配。

声明式请求通过当前快照中的 RestClient 发送。末端 interceptor 约束固定 origin、每次 DNS、请求大小和凭证，
有界读取并关闭响应后交给标准 converter；HTTP 非 2xx 映射为安全传输错误。Boot 的 Observation 仍生效，
声明式路径不生成 loadup.http.calls 的 operation 指标，以免动态 URI/方法参数产生高基数。

外层轻量代理只协调快照生命周期；每个快照缓存标准接口代理，refresh 后不复用旧 transport。
整个标准调用在读锁内完成，写锁等待调用结束后才关闭旧池；业务身份由方法参数或 HttpCredentialProvider 当次解析，
没有额外 ThreadLocal/token 缓存。内部入口鉴权和业务错误白名单属于应用，不属于传输组件。

调用方可用 `HttpTemplate.withDeadline` 为当前线程发起的同步 Service Client 调用绑定基于 `System.nanoTime()` 的总预算，
嵌套预算取最早截止时间。每次代理调用通过现有交换截止机制执行，预算覆盖代理调用、凭证解析、连接池等待和完整响应读取，
等待连接时取剩余预算与客户端 `acquire-timeout` 的较小值，池饱和仍按配置等待时间失败并记录 `loadup.http.pool.acquire`
的 timeout/interrupted 结果；超时取消在途请求且不自动重试；取消结束连接读取并释放执行线程占用的调用名额，
后续调用可继续获取名额，即使远端处理器尚未完成响应；外层业务处理与调用后的本地提交不在预算内。

## 应用名约定与隐式客户端

`HttpProperties.default-port`（默认 8080）和客户端名共同定义内部目标约定：省略 `base-url` 的客户端按
`http://<client-name>:<default-port>` 解析，并默认视为内部服务且允许私有/集群地址。显式 `base-url` 默认视为外部服务；需要内部部署标识头时，显式设置 `internal-service: true`。命名操作客户端仍应在配置中显式列出，以便在启动时校验
operation 表；声明式 Service Client 在首次创建时，如果同名客户端既不存在于显式配置也不存在于隐式集合，则按约定创建隐式客户端。
显式配置优先于隐式客户端。刷新时保留仍然有效且未被显式配置接管的隐式客户端，重新解析默认端口并替换连接池；关闭模板时一并释放。
隐式客户端与显式客户端使用相同的连接池、DNS 策略、指标注册和 origin 约束，不引入第二套传输。

## 内部服务信封与失败分类

内部服务线协议使用 commons-dto 的 `ServiceResult<T>`，分页为 `ServiceResult<PageDTO<T>>`。消费方基础设施通过
`ServiceInvoker.invoke/unwrap` 解包为 DTO；成功必须为 `SUCCESS/S` 且 data 非空，业务拒绝必须为非 `SUCCESS`、`status=F`、
data 为空且符合稳定码格式。成功缺失 data 或其他组合均视为协议/解码错误，不以空值或默认值继续业务。

四类失败保持独立：远端业务拒绝由 `RemoteBusinessException` 保留受限远端码和经 `RemoteErrorMapper` 或 fallback 得到的
本地码；远端系统故障（HTTP 5xx）为 `HttpCallException.REMOTE_SYSTEM`；连接、通信和超时为
CONNECTION/TIMEOUT/TRANSPORT，其中超时或无响应是未知结果；协议、JSON 和状态异常为 RESPONSE_DECODING 或
SERIALIZATION，401/403 为 REMOTE_AUTH，413 为 SIZE_LIMIT。远端文案、响应正文与 cause 不进入异常，任意异常消息不参与
码解析；不提供全局业务码重映射，也不把认证、系统或传输失败降为业务拒绝。

内部服务接口直接使用 ServiceInvoker。成功但空 data 的协议不支持。

声明式路径通过标准 configureMessageConverters / JacksonJsonHttpMessageConverter 绑定原 JsonMapper；
其余 Boot 定制与非 JSON 转换保留。共享 JSON 定制关闭 ACCEPT_FLOAT_AS_INT，阻止金额、版本、计数和序号的静默截断。

## 共享出站身份配置默认值

HttpClientDefaults.bind(environment, modulePrefix, targetApplication, Settings.class) 仅复用 Boot Binder 绑定默认配置，不负责认证。
模块显式配置优先，其次是 loadup.http.client.{service-id,audience,token-file}；
service-id 默认调用方 spring.application.name，audience 默认目标应用，token-file 默认 /var/run/loadup/secrets/<目标应用>.jwt。
多目标调用须分别指定 audience/token-file，避免把共享目标配置误用于另一服务。helper 不读/缓存 token、不设置全局认证头；
调用方仍逐次验证并读取凭证。旧 RPC 配置前缀不在此 helper 中提供兼容别名。

## 跨线程 Trace

HttpExchangeDeadline 在创建虚拟线程前捕获 Micrometer Observation 和 tracing 上下文，在 FutureTask 内恢复并关闭。RestClient 在该父上下文下创建客户端 Span、注入 W3C traceparent。线程超时取消和正常返回均退出作用域。不会把调用线程的认证状态、完整 MDC 或摘要对象传给工作线程。
