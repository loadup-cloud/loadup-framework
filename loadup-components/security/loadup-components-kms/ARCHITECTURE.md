# Kms 架构

## 目标与边界

业务侧通过 `KmsTemplate` 引用密钥。local binder 从应用 Bean 或资源加载 KeyStore，database binder 从 PostgreSQL 加载受密码保护的 PKCS#12 文件，两者分别加载和装配，共用独立的 [KeyStore 模块](#loadup-components-kms-keystore-实现) 执行 JCA 密码操作。文件生命周期见 [Database binder 架构](#loadup-components-kms-binder-database-实现)。

Aliyun binder 通过阿里云 KMS OpenAPI 执行密码操作，按业务 alias 使用当前密钥，历史操作支持可信保存的云端密钥版本引用。见 [Aliyun binder 架构](#loadup-components-kms-binder-aliyun-实现)。

## OpenBao Transit 后端

OpenBao 将密钥材料保留在服务端。下图及后续章节描述其运行和管理身份、协议与资源生命周期。

```mermaid
flowchart LR
    B[业务服务] --> T[KmsTemplate]
    A[授权管理流程] --> M[KmsKeyManager]
    T --> R[运行身份 TransitClient]
    M --> C[管理身份 TransitClient]
    R --> H1[独立 HttpTemplate / 连接池]
    C --> H2[独立 HttpTemplate / 连接池]
    H1 --> O[OpenBao Transit]
    H2 --> O
```

## 结构与职责

| 类型                                              | 职责                                                |
|---------------------------------------------------|-----------------------------------------------------|
| `KmsTemplate`                                     | 引用密钥执行密码操作，读取元数据和版本公钥          |
| `KmsKeyManager`                                   | 可选的生成、轮换、最低版本和受控导入                |
| `KmsSecretManager`                               | 可选的命名文本凭据创建、更新与当前值读取             |
| `KeyStoreKmsSecretManager`                       | Local 和 Database 共用的 AES-GCM 密文封装及名称校验 |
| `KmsKeyRef`                                       | 名称与调用方选择版本；0 表示操作时最新              |
| `KmsSignature`                                    | 原始字节、算法与版本；防御性复制，安全 `toString`   |
| `KmsCiphertext`                                   | 密钥身份及不透明 Transit 包装串，安全 `toString`    |
| `KmsTokenProvider` / `KmsManagementTokenProvider` | 各自身份的动态令牌来源                              |
| `OpenBaoClient`                                   | Transit 与 KV v2 路径、HTTP 状态映射与响应校验       |
| `KmsAutoConfiguration`                            | 显式启用、可替换 Bean、独立客户端资源生命周期      |

底层依赖为 KMS → HTTP → RestClient / Apache HttpClient 5；使用 Boot 提供的 Jackson 3 ObjectMapper、RestClient.Builder、可选
SSL Bundle 和 MeterRegistry。无需 Spring Vault，避免额外引入一套客户端、连接池和 Jackson 依赖。

Local 和 Database 复用 KeyStore 的 AES-GCM 加解密，将名称的 SHA-256 摘要绑定到加密内容中。两个 binder 以摘要定位记录，密文跨名称替换后无法正常读取。Local 文件和 PostgreSQL 表分别持久化当前密文，重启时根据配置加载原 AES 密钥。

## 密钥所有权与版本

密钥材料由 OpenBao 保管。应用只持有名称、版本、公钥、签名或密文。OpenBao
是版本和状态的唯一权威，组件不缓存最新版本；新签名和加密先读取元数据并将具体版本写入请求，即使并发轮换也不会混淆结果所属版本。代价是每次新操作多一次元数据请求，运行身份必须有该密钥的读取权限。

验签和解密根据保存的版本执行，先验证调用方预期密钥与输入记录一致；最低版本、能力及访问权限由服务器最终约束。组件无删除/导出/备份端点，但已有密钥是否可导出、其他身份是否能修改策略，由服务器治理决定。创建接口对已存在名称的行为不能用来证明既有密钥安全属性。

服务端全局关闭 upsert，运行令牌没有加密路径的 create 能力；仅在客户端先读取元数据并不足以抵御并发删除造成的自动新建问题。默认不自动轮换，支付渠道需将公钥登记与版本切换作为受控业务流程。

## 协议与算法

原始输入使用标准 Base64 传输。密码操作保持 Transit 的 `vault:vN:` 包装语义，签名门面将其转为原始签名字节，验签再重建包装。Base64
编码不是加密，不能将请求体输出到日志。

RSA 签名固定 SHA-256、`prehashed=false`，显式区分 PKCS#1 v1.5 与 PSS（hash 长度 salt）。调用方提交已经规范化的原始字节，避免混入渠道字段排序、业务
JSON 再序列化或双重摘要。AES-GCM 密文由 OpenBao 管理 nonce；首版不暴露手动 nonce、AAD 或派生上下文。

RSA 加密采用服务端 Transit 算法，不提供跨渠道报文兼容保证，也不做大文件分块；大数据使用 AES 或上层信封加密方案。SM2/SM4
不在当前后端能力范围内。

导入仅转发受控工具生成的 BYOK 包装串（SHA256），或公开 RSA PEM；不在应用内引入私钥解析与包装工具。导入请求关闭内部轮换；
`import_version`、证书登记与轮换协调留待业务需要。

## 认证与隔离

Transit 运行和密钥管理接口有独立 Provider 类型、令牌环境变量和专用 HTTP
池。OpenBao KV v2 使用运行身份和独立 HTTP 池。密钥管理与凭据管理分别通过开关启用。每次调用获取当前令牌，支持集成方替换动态登录/续租实现。身份策略按实际密钥和操作授权，管理接口不能直接映射成开放
Controller。

配置限制服务原点、挂载路径和密钥名称，避免动态输入控制远端地址。HTTPS 默认必需，本地 HTTP 明确启用；允许内部网络地址是因为
KMS 是可信配置中的内部服务。SSL Bundle 提供受信 CA/mTLS。HTTP 默认无重试和重定向，禁用失败后的本地密钥降级。

## 失败、资源与观测

验签返回 `false` 仅代表正常响应中的不匹配；鉴权失败、服务异常、无效响应独立抛 `KmsException`。无远端正文、令牌或底层
cause。输入在网络前限制大小，响应有有限长度，数字版本与布尔结果检查类型。创建/轮换超时属于结果未知，调用方先查状态再作决策。

Spring 关闭上下文时释放已经创建的池。通过 HTTP 固定标签 `client=kms|kms-admin|kms-secrets`、`operation=metadata|sign|...`
记录计时；不将密钥名、商户号、输入或签名作为指标标签。复用 Boot RestClient 观测机制；真实 Trace
传播及日志采集需消费工程验证，不假定外部全局拦截器一定脱敏。

## 验证与扩展

协议夹具用于检查路径、参数、身份、状态映射和签名与 JCA 的互操作；不是 OpenBao 的仿真实现，也不能证明服务端
ACL、TLS、持久化或解封流程。真实服务的轮换、历史数据、BYOK、公钥导入、封印/重启、ACL、续租和故障恢复是生产验收项。

后续仅按需求增加已验证的 OpenBao 能力，复用现有认证与运维设施。Signature 请求协议通过 `KmsTemplate`
使用远程密码操作，负责报文规范化、时间窗口和防重放；其原有本地签名接口不自动改成远程调用。消费者明确选择密钥所有权与调用方式，KMS
本身不依赖 Signature。

协议参考：[OpenBao Transit API](https://openbao.org/docs/api/secret/transit/)
；真实服务验收还需覆盖轮换、历史数据、BYOK、公钥导入、封印/重启、ACL、续租和故障恢复。

## 工件边界与实现

### loadup-components-kms-api 实现

API 与实现按 Maven 模块分开，业务只依赖 API；binder 负责算法、密钥存储/网络和自动装配。
KmsKeyManager 是独立管理契约，不表示所有 binder 都提供管理 Bean；本地 binder 当前仅提供运行操作。

统一契约与边界见 [KMS 架构](ARCHITECTURE.md)。本文按当前源码整理，不代表构建或运行验收。

### loadup-components-kms-binder-aliyun 实现

`AliyunKmsAutoConfiguration` 通过 `loadup.kms.enabled` 和 `loadup.kms.binder=aliyun` 装配 `AliyunKmsTemplate`。应用提供自己的
`KmsTemplate` 时，默认装配退让。默认 SDK 客户端通过 KMS Java SDK V2.0 的 `Config.setCredential` 接收显式配置的凭据客户端。ECS/ECI
实例角色由凭据客户端获取并刷新临时凭据，AK/SK 在创建 SDK 客户端时从部署环境读取。消费者依赖 KMS API。

业务 alias 直接进入 `DescribeKey`、`ListKeyVersions` 和密码操作的 `KeyId` 字段。RSA 的版本来自云端查询，版本结果存在歧义或请求期间
alias 改绑时，binder 拒绝不一致的响应。AES 的实际版本取自 `Encrypt` 响应，允许同一 CMK 在请求期间轮换。

签名与密文携带实际 CMK 和版本标识。验签按调用方指定的可信 alias 查找具有对应标签的已启用密钥，并校验指纹和真实密钥版本。公钥列举使用同一标签范围。解密将密文与相同的加密上下文传给
KMS，检查响应密钥身份后返回明文。请求使用 HTTPS、配置化超时和关闭自动重试的 SDK 调用。

协议参见阿里云 [AsymmetricSign](https://www.alibabacloud.com/help/en/kms/key-management-service/developer-reference/api-kms-2016-01-20-asymmetricsign)、[Encrypt](https://www.alibabacloud.com/help/en/kms/key-management-service/developer-reference/api-kms-2016-01-20-encrypt)
和 [Decrypt](https://www.alibabacloud.com/help/en/kms/key-management-service/developer-reference/api-kms-2016-01-20-decrypt)。

### loadup-components-kms-binder-database 实现

PostgreSQL 的 `kms_key_file` 表保存受密码保护的 PKCS#12 原始文件、文件 ID、审计时间和停用时间。文件 ID 由部署方分配。主键与单条插入语句保证并发导入同一 ID 时只有一次成功；停用保留记录和 ID。部署通过数据源选择固定 schema。

`DatabaseKmsAutoConfiguration` 在启用 KMS 并选择 database 时加载。已有业务 `KmsTemplate` Bean 时跳过文件和密码读取。默认只创建业务模板。启用管理开关后可注入 `DatabaseKmsKeyFiles`，首次部署也可用独立管理数据源构造该对象。

启动时按 ID 查询有效文件，在内存中用部署提供的密码打开 KeyStore 并校验密钥条目，再交给 [共享 KeyStore 模块](#loadup-components-kms-keystore-实现) 执行密码操作。文件不写入磁盘，数据库不保存密码。读取或导入产生的临时文件字节数组在使用后清零。数据库和 JCA 失败使用 KMS 错误分类，异常不带 SQL 参数或文件内容。

每个应用实例持有启动时的快照。后续密码操作不查询数据库。文件切换和停用的生效时机、历史别名保留要求见 [接入说明](README.md#loadup-components-kms-binder-database)。

### loadup-components-kms-binder-local 实现

LocalKmsAutoConfiguration 在显式启用 KMS 后装配，已有 KmsTemplate 时整套退让；各本地 Bean 仅在选择 local 时创建。
LocalKmsProperties 绑定 loadup.kms.local，默认 PKCS12，通过 ResourceLoader 只读加载既有 KeyStore。
密码从指定的 Spring Environment 属性名获取；临时 char[] 在加载结束时清空，LocalKmsKeyStore 保留自身的防御性副本。
应用自定义 LocalKmsKeyStore 时跳过文件与密码读取。无配置或加载失败时终止装配，不生成临时替代密钥。

LocalKmsTemplate 在 Local binder 中装配，密码操作由 [共享 KeyStore 模块](#loadup-components-kms-keystore-实现) 实现。
不提供轮换或管理 Bean。local:v1: 密文保留原后端格式；不导出私钥。
AuthServer 仅通过 kms-api 使用本组件，由集成应用选择 local binder；SAS 不依赖 local 的实现类。

统一契约与边界见 [KMS 架构](ARCHITECTURE.md)。待验收：KeyStore 装载、密钥版本选择、重放及轮换。

### loadup-components-kms-binder-openbao 实现

OpenBaoKmsTemplate 将标准 API 转为 Transit 请求，私钥和对称密钥留在远端后端；组件不提供密钥导出。
独立连接池共享 LoadUp HTTP 的地址策略、TLS、大小限制和观测；无自动重试/重定向。凭证按请求读取。
OpenBao 密文与 local 密文不可交换；切换后端前明确历史密文和签名的保留方案。

统一契约与边界见 [KMS 架构](ARCHITECTURE.md)。本文按当前源码整理，不代表构建或运行验收。

### loadup-components-kms-keystore 实现

`KeyStoreKmsTemplate` 使用 JCA 完成密钥条目查找、RSA 签名验签、AES-GCM 加解密及元数据查询。依赖方向为 Local 或 Database
binder → KeyStore 模块 → KMS API。

两个 binder 分别装配自己的 `KmsTemplate`。Local 从 Spring Resource 或应用提供的 KeyStore Bean 取得密钥，Database 从
PostgreSQL 读取并校验 PKCS#12。共享实现接收已打开的 KeyStore，并持有条目密码的防御性副本。各 binder 管理自己的配置、凭证来源和加载生命周期。
