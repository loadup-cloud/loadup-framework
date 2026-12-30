# LoadUp OAuth Server

统一 OAuth2 授权服务器、JWT 资源服务器与可选的标准 JDBC 存储集成。

| 能力 | 开关或接口 | 约束 |
| --- | --- | --- |
| KMS 签名与公钥发布 | auth-server.enabled | KMS 保存私钥，组件只发布公钥 |
| OAuth2/OIDC 协议 | auth-server.protocol-endpoints-enabled | 应用选择通用协议或专用链 |
| 资源端验证 | resource-server.enabled | 签名、时效、issuer、audience、token_use |
| 客户端数据库管理 | RegisteredClientRepository | 不执行启动配置同步 |
| 授权及同意持久化 | oauth.persistence.enabled | Spring 标准 JDBC 实现 |
| 业务 claims | OAuth2TokenCustomizer | 应用负责身份与授权语义 |
| 客户端生命周期 | OAuthClientManager | 标准注册字段、策略校验、停用与凭证轮换 |

引入 `loadup-components-oauth-server-core` 使用实现；只需身份契约的消费者引入 `loadup-components-oauth-server-api`。
开关完整前缀为 `loadup.security`。资源服务只需要：

```yaml
loadup:
  security:
    resource-server:
      enabled: true
      issuer-uri: https://issuer.example
      audience: orders
```

普通 Web API 的认证或授权失败返回 HTTP 200 `FailureResponse`。`/api/internal` 以及共享配置 `loadup.internal-api.path-prefixes` 匹配的内部服务 API 返回 HTTP 401/403 `ServiceResult`，错误码为 `UNAUTHENTICATED` 或 `ACCESS_DENIED`；不把内部路由放在 `/api/internal` 下时，宿主须显式配置前缀：

```yaml
loadup:
  internal-api:
    path-prefixes:
      - /api/orders/operations
```

`InternalApiAutoConfiguration` 在 runtime 模块注册唯一的 `InternalApiPathMatcher`，Resource Server 和 WebMVC 共用同一规则：前缀按路径段匹配，忽略空项、去除末尾 `/`，非法前缀启动失败。安全过滤链与 MVC 错误处理不会对同一路径作出不同的内部/Web 判断。

独立授权服务还需启用 `auth-server.enabled`，配置 issuer、audience、KMS signing key；启用 JDBC 时显式引入 JDBC/Flyway/数据库驱动并加入 `classpath:db/migration/framework/common/oauth2-server` 和 `classpath:db/migration/framework/{vendor}/oauth2-server`。
协议链不读取 YAML 客户端目录。管理方通过 `OAuthClientManager` 创建和更新注册；它使用 Spring `RegisteredClient` 作为授权字段输入，并负责生成和散列客户端凭证。不要直接将此管理对象暴露为未经保护的 HTTP API；嵌入它的管理边界必须认证并授权调用者。

### 签名密钥轮换

配置 `loadup.security.auth-server.signing.active-key.name` 即可按 alias 签发 JWT。省略 `version` 或设为 `0` 时，签发端每次读取当前公钥，JWT 的 `kid` 为 `alias.公钥指纹`。JWKS 通过 KMS binder 查询并发布该 alias 的当前及历史公钥。显式正整数版本沿用 `alias-vN`，升级前签发的此类 JWT 可通过 `signing.verification-keys` 保留原来的公钥引用。

每个 binder 从后端读取仍受信任的历史公钥，OAuth Server 可以在重启后重新发布 JWKS。保留旧密钥的验签权限或公钥至少到旧 JWT 到期。

详见 [架构](ARCHITECTURE.md)、[API](#loadup-components-oauth-server-api)、[Core](#loadup-components-oauth-server-core)。

## 按工件接入

### loadup-components-oauth-server-api

需要共享主体接口、OAuth 客户端管理 DTO 或路径契约的模块可在导入 Framework BOM 后引入此工件。

```xml
<dependency>
    <groupId>io.github.loadup-cloud</groupId>
    <artifactId>loadup-components-oauth-server-api</artifactId>
</dependency>
```

业务身份实现可用 `LoadUpSubject.subjectId()` 暴露统一主体标识。客户端管理接入方按需复用 `OAuthClientCreateRequest`、`OAuthClientDetails` 和 `OAuthClientCredentialResponse` 等契约。运行时启用签发、验签或 JDBC 存储时，按 [Core 接入说明](#loadup-components-oauth-server-core) 配置宿主。

[API 架构](ARCHITECTURE.md#loadup-components-oauth-server-api-实现)

### loadup-components-oauth-server-core

| 能力 | 实现 |
| --- | --- |
| 签名 | KmsTemplate + JwtEncoder |
| 授权端 | Spring Security OAuth2 Authorization Server |
| 资源端 | Spring Security JWT Resource Server |
| 客户端、授权、同意存储 | Spring JDBC 标准接口及实现 |
| 客户端生命周期管理 | OAuthClientManager，标准 RegisteredClient 字段输入，凭证仅返回一次 |
| 回归测试 | src/test，含原 SAS、资源端及 KMS 边界用例 |

各能力独立启用，默认不创建授权端或 JDBC 存储。配置、依赖与数据库归属见[组件架构](ARCHITECTURE.md)。
原独立测试模块说明保存在 [TESTING.md](loadup-components-oauth-server-core/TESTING.md)，其中历史运行方式不再适用；统一在本模块运行测试。

管理器提供 `create`、`get`、`updateAuthorization`、`disable`、`setCredentialExpiry` 和 `rotateCredential`。`get` 返回管理元数据且把 secret hash 置空。创建/轮换使用随机 32 字节 secret，URL-safe Base64 无填充（43 字符）；仅散列进入 JDBC 存储，明文只通过返回值交付一次，返回对象的 `toString()` 会脱敏。ID 和 client ID 创建后固定。授权更新保留 ID、client ID 与凭证；停用后没有启用/重启用方法。调用者必须通过独立管理边界认证并授权；此组件不提供管理 HTTP API，也不接入 OpenBao KV。

自动装配管理器依赖单一 `DataSourceTransactionManager`（含 `JdbcTransactionManager`）、同一 DataSource 的 JDBC 操作及框架共享 Clock。管理变更在目标行锁和事务中执行，不使用启动同步或全局锁，无需额外 schema 变更。当前单 secret 轮换没有宽限期；已有 JWT 仍有效至各自过期时间。

创建时尚无可锁定的行，因此在 PostgreSQL 事务内分别锁定 client ID 与注册 ID（按固定顺序的标识级 advisory lock），防止标准仓储 upsert 覆盖并发创建；唯一索引继续作为最终约束。修改已有记录使用行锁。这些锁只覆盖单次管理操作，不存在启动目录同步或全局注册锁。

`OAuthClientManagement` 在生命周期管理器之上提供通用请求/响应适配：创建采用 client_credentials / client_secret_basic，授权字段支持名称、scope、audience、业务属性和令牌有效期，DTO 通过 Spring MapStruct 转换。保留的 settings/loadup 元数据不可通过业务属性覆盖。HTTP 控制器、权限及操作审计由使用方提供；Pay Admin 通过 OAuth server 的内部管理接口复用该能力。
