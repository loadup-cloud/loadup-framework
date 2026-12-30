# OAuth Server 架构

## 发布边界

组件只有 `loadup-components-oauth-server-api` 和 `loadup-components-oauth-server-core` 两个发布模块。
API 提供轻量身份接口 `LoadUpSubject`、客户端元数据键 `OAuthClientSettings` 及客户端管理请求/响应契约，不创建 Bean，不依赖 SAS 或 KMS。
Core 包含授权端签发、资源端验证、标准 JDBC 持久化、配置绑定及全部测试。
`authserver` / `resourceserver` Java 包表达不同协议角色；模块合并不合并安全链或令牌信任范围。

## 独立装配

- `loadup.security.auth-server.enabled=true`：启用 KMS 签发、JWKS/settings；缺省关闭。
- `loadup.security.auth-server.protocol-endpoints-enabled=true`：在签发启用基础上提供通用 OAuth2/OIDC 协议链；关闭可由应用提供专用协议链，或只使用 encoder。
- `loadup.security.resource-server.enabled=true`：只启用资源端 JWT 校验；不要求 KMS、客户端库或授权数据库。认证/授权失败在普通 Web API 写 HTTP 200 `FailureResponse`，在 `/api/internal` 和共享 `loadup.internal-api.path-prefixes` 匹配的内部 API 写 HTTP 401/403 `ServiceResult`；前缀按路径段匹配，空项跳过，非法前缀启动失败。共享 `InternalApiPathMatcher` 由 runtime 的 `InternalApiAutoConfiguration` 提供，Resource Server 与 WebMVC 注入同一 Bean，保证安全过滤链和 MVC 错误/包装判断一致。
- `loadup.security.oauth.persistence.enabled=true`：存在同源 JDBC/事务管理器及共享 Clock 时提供客户端、授权、同意记录存储；缺省关闭。

Core 直接依赖 Spring Security OAuth2 库，不引入 Boot Authorization Server starter，避免仅引入组件就触发 Boot 默认授权服务装配。
JDBC 和 Boot SQL 依赖可选；应用主动引入 JDBC starter。协议签发与资源端同时启用时，资源端 decoder 负责 issuer/audience/token_use；本地签发 decoder 不覆盖它。同一应用同时签发和验签、且 issuer 相同且未显式指定外部公钥/JWKS 时，资源端直接使用本地公钥，但仍完整校验 issuer、audience、时效和用途。

## 签发与访问受保护资源

```mermaid
sequenceDiagram
    participant Client as OAuth 客户端
    participant Issuer as OAuth 授权服务
    participant KMS as KMS binder
    participant Resource as 资源服务
    Client->>Issuer: 使用已注册凭证请求令牌
    Issuer->>Issuer: 校验客户端状态与授权
    Issuer->>KMS: 使用当前签名密钥签发
    Issuer-->>Client: 返回带 kid 的 JWT
    Client->>Resource: 携带 Bearer token 发起业务请求
    Resource->>Issuer: 按需获取或刷新 JWKS
    Resource->>Resource: 核对签名、时效、issuer、audience 与用途
    Resource-->>Client: 执行业务授权后的结果
```

## 标准接口与数据所有权

协议客户端存储使用 `RegisteredClientRepository` / `RegisteredClient`；授权和同意使用 `OAuth2AuthorizationService` / `OAuth2AuthorizationConsentService`。实现分别为 Spring 的 JDBC 实现，允许通过标准 Bean 替换。
`OAuthClientManager` 在标准注册字段上提供创建、授权更新、停用、凭证到期设置和凭证轮换。创建与轮换由服务端生成 32 字节随机 secret，以 URL-safe Base64 无填充字符串形式返回一次，并只把密码编码器生成的散列写入标准客户端记录。`IssuedClientCredential.toString()` 隐去 secret；调用者仍须避免读取后记录、持久化或回显明文。
创建模板必须使用标准 `RegisteredClient` 字段且不带 secret 或 secret expiry。注册 ID 与 client ID 创建后不可更新。授权更新只改授权字段并保留凭证状态；停用客户端不会因凭证轮换而重新启用。凭证轮换立即替换单一有效 secret，没有新旧凭证并行窗口。`setCredentialExpiry` 允许设置过去时间以立即使凭证失效。
`get` 返回可供管理读取的标准注册信息，但会清除 secret hash。组件没有启用/重新启用操作；授权更新会保留现有的 enabled 状态。
不另造协议 CRUD、YAML 注册目录或启动同步 SPI。`OAuthClientSettings.ENABLED` 与 `AUDIENCE` 是可选元数据键，具体业务策略由应用实现 `OAuthClientPolicy` 验证，Pay 的策略只属于 Pay 应用。

`LifecycleRegisteredClientRepository` 作为协议视图，在所有标准客户端查找中排除已停用或 secret 已过期的注册。签发时 `OAuthClientTokenValidator` 再读取当前客户端记录，并校验当前有效状态、secret、grant 和 scope；更改授权后不会继续用旧认证快照签发。
客户端管理更新使用本地 JDBC 事务，并对目标客户端行执行 `FOR UPDATE`，以串行化同一记录的并发管理变更；没有启动期全局注册锁。自动装配管理器要求单一 `DataSourceTransactionManager`（包括其 `JdbcTransactionManager` 子类）、同一 DataSource 上的 JDBC 操作及框架共享 Clock。管理更新不修改标准 OAuth 表结构。

管理器不是公开管理 HTTP API。任何嵌入 `OAuthClientManager` 的控制器、作业或运维进程都必须自行认证并授权调用者。此版本不集成 OpenBao KV 保存/交付客户端 secret；KMS 的 JWT 签名路径保持不变。凭证轮换或停用只阻止后续认证和签发，已签发 JWT 仍可验证直到各自到期。
业务身份和 claims 通过标准 `OAuth2TokenCustomizer<JwtEncodingContext>` 定制。框架不强制租户字段，也不依赖商户、Pay 权限或用户目录。

数据库是客户端授权的唯一持久化来源。应用启动不导入配置、不覆盖客户端、不轮换凭证、不清理目录，因此没有启动注册同步锁。
密钥散列、grant、scope、redirect URI、有效期等使用标准模型；OAuthClientManager 负责生成和散列凭证，管理边界负责审批授权。
修改数据库授权只影响后续签发；已签发 JWT 的本地验证不提供即时撤销。

## 数据库迁移

Core 在 `classpath:db/migration/framework/{vendor}/oauth2-server` 提供 PostgreSQL 与 MySQL 的客户端、授权、注册锁表迁移，在 `classpath:db/migration/framework/common/oauth2-server` 提供共用的同意表迁移。
宿主应用显式选择 OAuth 的方言目录和共用目录，启动时由 Flyway 执行。
Pay 特定的旧 settings 清理由 Pay 自身迁移负责。

## 测试

全部单元和集成测试位于 core/src/test，旧独立测试模块与资源端测试均迁入此处。
已有的 KMS 边界测试及测试说明保留。数据库集成验证、签发/验签验证需在本地运行，静态检查不能代替它们。

管理变更在 client settings 中递增内部 revision（无需新增表列）。协议认证中的密码散列升级同样锁行并核对 revision，旧认证快照不能覆盖刚发生的停用、轮换或授权修改。散列重编码不改变 revision；签发前检查的是管理版本，避免将同一密码的并发重编码误判为凭证轮换。低层 RegisteredClientRepository 写入口用于协议集成，管理变更统一调用 OAuthClientManager。

创建时尚无可锁定的行，因此在 PostgreSQL 事务内分别锁定 client ID 与注册 ID（按固定顺序的标识级 advisory lock），防止标准仓储 upsert 覆盖并发创建；唯一索引继续作为最终约束。修改已有记录使用行锁。这些锁只覆盖单次管理操作，不存在启动目录同步或全局注册锁。

版本 0 的签名始终按 alias 选择当前密钥。动态 JWKS 通过 `KmsTemplate.verificationKeys(alias)` 读取仍受信任的版本，公钥指纹组成 JWT 的 `kid`。

## 工件边界与实现

### loadup-components-oauth-server-api 实现

#### 契约边界

`LoadUpSubject` 统一主体标识，`OAuthClientSettings` 定义客户端启用状态等元数据键。`OAuthClientManagementPaths` 与管理请求、授权视图和凭证响应定义适配层可复用的协议契约。API 发布独立轻量 JAR，签发、认证、事务、密码编码与存储实现归 Core 和宿主应用。

管理适配器用授权视图返回标准客户端信息。创建和轮换时通过专用凭证响应交付新 secret，调用方按敏感字段处理该结果。宿主负责管理入口的认证、授权和审计。

[API 接入](README.md#loadup-components-oauth-server-api) · [OAuth Server 总体设计](ARCHITECTURE.md) · [Core 实现](#loadup-components-oauth-server-core-实现)

### loadup-components-oauth-server-core 实现

实现签发、资源端验证、可选 JDBC 存储和数据库客户端生命周期管理；按角色分包和独立自动配置，详见[组件架构](ARCHITECTURE.md)。

`OAuthClientManager` 使用标准 `RegisteredClient` 字段作为输入。它生成并仅一次返回明文凭证，存储端只收到密码散列。授权更新保留注册 ID、client ID 和凭证；停用及凭证到期由协议仓储在查找时执行过滤。每次签发还会核对当前 grant、scope 与凭证。管理写入使用单条记录的 JDBC 行锁和本地事务；自动装配要求单一 `DataSourceTransactionManager`（包括 `JdbcTransactionManager`）、同库 JDBC 与共享 Clock。没有新增数据库列或公开 HTTP 管理 API。

资源服务器在过滤层处理认证和授权失败：普通 Web API 返回 HTTP 200 `FailureResponse`，`/api/internal` 及共享配置 `loadup.internal-api.path-prefixes` 返回 HTTP 401/403 `ServiceResult`，响应不包含 decoder 细节。内部路径由 runtime 的 `InternalApiPathMatcher` 统一判定，WebMVC 使用同一 Bean。
