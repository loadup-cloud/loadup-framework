# LoadUp Kms

提供 local、database、OpenBao Transit 和 Aliyun 四种 KMS binder，默认选择 local。应用传入密钥引用与待处理字节，由所选后端执行加解密或签名。local 使用应用提供的 KeyStore，database 从 PostgreSQL 加载指定的 PKCS#12；OpenBao 后端的私钥与对称密钥留在远端。适用于商户请求签名、通知签名及敏感字段加密。

## 能力矩阵

| 能力     | 首版契约                                                                              |
|----------|---------------------------------------------------------------------------------------|
| 后端     | API + local/database/OpenBao/Aliyun 独立 binder；OpenBao 复用 LoadUp HTTP                                           |
| OpenBao 密钥生成 | RSA 2048/3072/4096、AES-256-GCM；新建请求关闭导出与明文备份                           |
| 加解密   | 字节输入；密文保留密钥名称、版本及后端包装串                                      |
| 字符串凭据 | 四种 binder 均支持按名称创建、更新和读取。Local 写入密文文件，Database 写入 PostgreSQL，远程 binder 使用原生凭据存储 |
| 签名验签 | SHA-256 + RSA PKCS#1 v1.5 / RSA-PSS；输入为原始字节，组件不做参数排序                 |
| 签名输出 | 原始签名字节及 Base64；保存名称、版本、算法以支持历史验签                             |
| OpenBao 管理操作 | 创建、轮换、最低版本配置、读取公钥、导入公钥或已经按 BYOK 包装的密钥                  |
| OpenBao 凭证 | 环境变量或自定义 Provider；每次请求重新读取；管理身份独立                             |
| 网络     | HTTPS、SSL Bundle、超时、连接池、请求/响应大小限制；无自动重试和重定向                |
| 可观测性 | 复用 HTTP 的计时与 Boot RestClient 观测，固定客户端与操作名                           |
| 暂不提供 | SM2/SM4、证书生命周期、登录续租、批量接口、AAD/派生密钥、导出/备份/删除接口、管理页面 |

KMS 默认关闭。local 需要应用提供 KeyStore，database 需要已导入的密钥文件，OpenBao 和 Aliyun 需要已有的远程服务。OpenBao 的部署、初始化和解封由运维负责。导出关闭是服务端策略，不等同于
HSM 硬件保护。既有密钥的策略由运维检查，创建请求不会重写已有密钥的安全属性。

## Database 接入

引入 `loadup-components-kms-binder-database`，设置 `loadup.kms.enabled=true`、`loadup.kms.binder=database` 和 `loadup.kms.database.file-id`。应用启动时读取指定密钥文件。建表、导入、切换和停用见 [Database binder 接入说明](#loadup-components-kms-binder-database)。

## Aliyun 接入

引入 `loadup-components-kms-binder-aliyun` 并设置 `loadup.kms.binder=aliyun`。使用阿里云 KMS Java SDK V2.0 的区域共享网关，支持 ECS/ECI 实例 RAM Role 或 AK/SK 凭据，业务代码使用 KMS alias，签名和密文携带原生密钥版本。配置与能力矩阵见 [Aliyun binder](#loadup-components-kms-binder-aliyun)。

## OpenBao 接入

先引入 `loadup-framework-bom` BOM，再添加：

```xml
<dependency>
    <groupId>io.github.loadup-cloud</groupId>
    <artifactId>loadup-components-kms-binder-openbao</artifactId>
</dependency>
```

该组件传递引入 HTTP、RestClient 和 Jackson 3。KMS 使用自己管理的连接池，不需要定义 `loadup.http.clients`；全局 HTTP
客户端可正常共存。

## 配置

```yaml
loadup:
  kms:
    enabled: true
    binder: openbao
    endpoint: https://openbao.internal:8200
    mount: transit
    token-env: OPENBAO_TOKEN
    management-enabled: false
    management-token-env: OPENBAO_MANAGEMENT_TOKEN
    connect-timeout: 3s
    read-timeout: 10s
    max-input-bytes: 65536
    # namespace: payments
    # ssl-bundle: openbao
```

`endpoint` 只接受服务原点，不能含账号密码、查询参数或 `/v1` 路径。`mount` 可为 `payments/transit`；`namespace`
是可选请求头，只有服务端已配置相应命名空间时使用。生产使用 HTTPS；本地调试 HTTP 必须显式设置 `allow-insecure-http: true`
。SSL Bundle 沿用 Spring Boot 的 CA 与客户端证书配置。

`max-input-bytes` 限制原始输入，默认 64 KiB、最大 1 MiB，网络响应也有上限。RSA 加密受单块 OAEP 长度限制，不能用于大报文；一般业务数据使用
AES，组件不做 RSA 分块。默认连接池每个身份独立，凭证不是普通配置中的字符串。

默认从进程环境读取 `OPENBAO_TOKEN`。组件不会启动时访问服务；未设置凭证时首次调用返回 `AUTHENTICATION`。生产可注入
`KmsTokenProvider`，由集成方完成 AppRole/Kubernetes 登录、缓存和续租：

```java
@Bean
KmsTokenProvider kmsTokenProvider(MyOpenBaoSession session) {
    return session::currentToken;
}
```

管理接口只有 `management-enabled: true` 时创建，使用 `KmsManagementTokenProvider` 或独立的 `OPENBAO_MANAGEMENT_TOKEN`
。不要将管理令牌授权给业务请求。

## 业务操作

构造器注入 `KmsTemplate`：

```java
byte[] canonical = canonicalRequest.getBytes(StandardCharsets.UTF_8);
KmsSignature signature = kms.sign(
        new KmsKeyRef("merchant-signing", 1),
        KmsSignatureAlgorithm.RSA_SHA256_PKCS1,
        canonical);
String channelSignature = signature.base64();
boolean valid = kms.verify(new KmsKeyRef("merchant-signing", 1), signature, canonical);
String publicPem = kms.publicKey(new KmsKeyRef("merchant-signing", 1));

KmsCiphertext ciphertext = kms.encrypt(KmsKeyRef.latest("sensitive-fields"), plaintext);
byte[] original = kms.decrypt(KmsKeyRef.latest("sensitive-fields"), ciphertext);
```

`version = 0`（`latest`）在新签名/加密时读取最新版本并固定到这次操作。支付渠道应使用渠道已注册公钥对应的明确版本；先登记新公钥、验证成功后再切换签名版本。历史签名和密文需要保存它们自身的版本。

`verify` 的 `expectedKey` 校验调用方期望的名称；传入明确版本还会检查版本一致。收到外部 Base64 签名时，使用已认证商户绑定的密钥信息构造
`new KmsSignature(name, version, algorithm, Base64.getDecoder().decode(externalSignature))`，不要从未经认证的输入决定密钥引用。内容不匹配返回
`false`；服务不可用、拒绝访问、协议错误抛异常，不伪装成验签失败。

PSS 使用 SHA-256、MGF1-SHA256、32 字节 salt；PKCS#1 输出等价于 Java `SHA256withRSA`。组件不提供渠道规范化、证书解析、nonce
防重放或商户授权，这些由上层协议负责。Transit 密文不等同于微信等渠道要求的特定 AES 报文格式。

## 字符串凭据管理

选择 binder，启用 `loadup.kms.enabled=true` 和 `loadup.kms.secrets-enabled=true`，再注入 `KmsSecretManager`。
凭据名称由业务传入。Local 和 Database 共用 `loadup.kms.secret-key-alias` 指定专用 AES 条目，OpenBao 可另设 `loadup.kms.secret-mount`。

```java
secrets.create("payments-api-token", initialValue);
secrets.update("payments-api-token", rotatedValue);
String currentValue = secrets.get("payments-api-token");
```

`create` 保留已有凭据，`update` 替换已有凭据的当前值，`get` 直接读取当前值。远程后端管理各自的历史版本。名称接受 1 到 128 个英文字母、数字、
下划线或连字符，值为 1 到 30,720 个 UTF-8 字节。调用方从受控来源提供明文，并避免把返回值写入日志。

- **Aliyun** 复用现有 Java V2.0 SDK 和 RAM Role 或 AK/SK。创建通用文本凭据时使用服务端默认加密配置，已有凭据沿用原来的加密密钥。
  读取授予 `kms:GetSecretValue`，受控写入流程按需授予 `kms:CreateSecret` 和 `kms:PutSecretValue`，自管密钥还需相应的密钥权限。
  [Aliyun 凭据授权](https://www.alibabacloud.com/help/en/kms/key-management-service/security-and-compliance/authorization-information)
- **OpenBao** 先启用 KV v2，默认挂载点为 `secret`，凭据保存为 `value` 字段。读取身份需要 `<mount>/data/<name>` 的 `read`，
  创建需要 `create`，更新需要同一路径的 `patch` 和 `<mount>/metadata/<name>` 的 `read`。更新用当前版本执行比较并写入，遇到并发变更会失败。
  [OpenBao KV v2](https://openbao.org/docs/secrets/kv/kv-v2/)
- **Local** 将 AES-GCM 密文写入 `loadup.kms.local.secret-directory`，应用重启后用同一个目录和 AES 密钥读取。
  [Local 接入](#字符串凭据)
- **Database** 将 AES-GCM 密文写入应用 schema 的 `kms_secret` 表，应用重启后用同一个 schema 和 AES 密钥读取。
  [Database 接入](#字符串凭据)

## 密钥管理与导入

构造器注入可选 `KmsKeyManager`，管理功能应只暴露给受授权的管理流程：

```java
manager.create("merchant-signing", KmsKeyType.RSA_2048);
manager.create("sensitive-fields", KmsKeyType.AES_256_GCM);
manager.rotate("sensitive-fields");
manager.setMinimumVersions("sensitive-fields", 2, 1);
```

最低版本配置可能使旧密文无法解密或旧签名无法验签；提高最低解密版本前先完成数据迁移并确认历史保留要求。超时后的创建/轮换状态可能已经生效，应查询
OpenBao 状态，不能盲目重试。

已有渠道密钥可导入，但首版不接受明文私钥：

1. `wrappingPublicKey()` 获取 OpenBao wrapping 公钥。
2. 在受控离线工具中按 OpenBao BYOK 格式（SHA-256 OAEP + AES-KWP）包装私钥/对称密钥。
3. 调用 `importWrappedKey(name, type, wrappedBytes)`；这里传入的是完整的包装二进制，不能是明文 DER/PEM，组件不替调用方执行包装。
4. `importPublicKey(name, type, pem)` 导入 `BEGIN PUBLIC KEY` 格式的 RSA 公钥，只能执行该公钥支持的操作。

导入请求显式禁用 OpenBao 内部轮换，避免误替换渠道注册密钥。新增导入版本、重包装旧密文及完整 BYOK 工具暂未封装。

## OpenBao 权限与部署准备

运维先启用 Transit 挂载，建议全局关闭加密接口自动创建密钥：

```shell
bao secrets enable transit
bao write transit/config/keys disable_upsert=true
```

按已绑定密钥逐一授予运行权限，示例策略：

```hcl
path "transit/keys/merchant-signing" { capabilities = ["read"] }
path "transit/sign/merchant-signing/sha2-256" { capabilities = ["update"] }
path "transit/verify/merchant-signing/sha2-256" { capabilities = ["update"] }
path "transit/keys/sensitive-fields" { capabilities = ["read"] }
path "transit/encrypt/sensitive-fields" { capabilities = ["update"] }
path "transit/decrypt/sensitive-fields" { capabilities = ["update"] }
```

运行身份不授予密钥创建、配置、轮换、导出或备份权限，加密路径只授予 `update`。管理身份按管理范围授予 `keys/{name}` 的
`create/update`、`keys/{name}/rotate`、`config`、`import` 的 `update` 和 `wrapping_key` 的 `read`。修改挂载名时同步修改策略路径；使用真实
OpenBao 验证 ACL 匹配后再接入业务。

运维负责持久存储、解封、HA、备份恢复、审计设备与访问策略；应用不得记录请求体、令牌、明文及签名字节。商户到密钥的映射和管理操作审批/审计归上层业务，不由组件建表。

## 失败语义与验证

`KmsException.getCode()` 提供 `AUTHENTICATION`、`ACCESS_DENIED`、`NOT_FOUND`、`INVALID_REQUEST`、`UNAVAILABLE`、`TRANSPORT`、
`INVALID_RESPONSE`；异常不保留远端报文或底层异常，以免泄漏密码材料。服务失败不会降级到本地私钥。

已编写本地协议夹具测试及自动装配测试，涵盖独立身份、凭证变更、密钥版本、JCA 签名互操作、异常脱敏、不重试及输入限制；它们不代表真实
OpenBao 已验证。遵循仓库约定，本次不执行测试。用户可定向运行：

```shell
mvn clean -pl loadup-components/security/loadup-components-kms -am test \
  -Dtest=OpenBaoKmsTest,KmsAutoConfigurationTest \
  -Dsurefire.failIfNoSpecifiedTests=false -Dspotbugs.skip=true -Dspotless.skip=true
```

真实服务验收仍需覆盖密钥轮换、历史数据、BYOK、公钥导入、封印/重启、ACL、续租和故障恢复。设计见
[ARCHITECTURE](ARCHITECTURE.md)，协议依据为 [OpenBao Transit API](https://openbao.org/docs/api/secret/transit/)。

## Local binder

引入 `loadup-components-kms-binder-local` 依赖，设置 `loadup.kms.enabled=true`（`loadup.kms.binder` 默认为 `local`），可由应用提供 `LocalKmsKeyStore` Bean，或使用 [local binder 的文件加载配置](#loadup-components-kms-binder-local)。Bean 包含已加载的 Java KeyStore 和各密钥条目共用的密码；集成方负责生成、导入和持久化 KeyStore，加载器只读打开既有文件。RSA 私钥条目需要证书链，AES 密钥使用 SecretKeyEntry。可用 Java 的 KeyPairGenerator 和 KeyGenerator 生成密钥，RSA 条目还需配套证书。

本地实现支持 RSA SHA-256 签名和验签、AES-GCM 加解密以及公钥和元数据查询。别名对应 KMS 密钥名，目前只支持版本 1，不提供密钥轮换或管理接口。本地密文使用 `local:v1:` 前缀，与 OpenBao 密文不可互换；切换后端前须保留原有后端以解密历史数据。不要把密码或密钥写入普通配置文件。

## 按工件接入

[api](#loadup-components-kms-api) · [binder-aliyun](#loadup-components-kms-binder-aliyun) · [binder-database](#loadup-components-kms-binder-database) · [binder-local](#loadup-components-kms-binder-local) · [binder-openbao](#loadup-components-kms-binder-openbao) · [keystore](#loadup-components-kms-keystore)

### loadup-components-kms-api

坐标：io.github.loadup-cloud:loadup-components-kms-api，版本由 LoadUp BOM 管理。

提供 KmsTemplate、KmsKeyRef、KmsSignature、KmsCiphertext、元数据和管理接口契约。仅依赖 commons-error/commons-json，不装配后端或发起网络调用。
运行时选择一个 binder；默认推荐 local，需要远程 Transit 时选 OpenBao。构造器注入 KmsTemplate，使用 sign/verify/encrypt/decrypt/publicKey/metadata。

名称、版本、算法和密文字节属于契约；不要从不可信请求决定密钥引用。密文由产生它的 binder 解密。

`new KmsKeyRef(name)` 与 `KmsKeyRef.latest(name)` 等价，默认版本为 0。使用云端原生版本的 binder 可通过结果的 `keyRef()` 返回实际密钥版本，用于之后按原密钥验签或解密。

`currentSigningKey(alias)` 返回实际签名版本及公钥，`verificationKeys(alias)` 列出该 alias 仍受信任的公钥。按指纹调用 `verify` 时由业务提供可信 alias，binder 从后端筛选匹配的版本。

`KmsSecretManager` 是可选的字符串凭据接口，支持按名称创建、更新及读取当前值。运行时由选中的 binder 装配，配置见 [接入说明](#字符串凭据管理)。

### loadup-components-kms-binder-aliyun

引入 BOM 管理的 `io.github.loadup-cloud:loadup-components-kms-binder-aliyun`，使用阿里云 Java SDK V2.0（
`com.aliyun:kms20160120`）的区域共享网关。业务代码注入 `KmsTemplate`，密码操作在阿里云 KMS 执行。

#### 能力矩阵

| 能力       | 契约                                                                                                |
|------------|-----------------------------------------------------------------------------------------------------|
| 签名验签   | RSA 2048 / 3072 位，SHA-256 PKCS#1 v1.5 或 RSA-PSS                                                  |
| 加解密     | `Aliyun_AES_256` 对称密钥。单次加密可以传入 1 到 6144 字节                                          |
| 密钥读取   | `DescribeKey` 查询状态、类型及对称主版本，`ListKeyVersions` 获取 RSA 版本，`GetPublicKey` 查询公钥  |
| 密钥定位   | 应用传入的密钥名对应阿里云 `alias/<名称>`                                                           |
| 版本       | 签名和密文携带 KMS 返回的原始密钥及版本 ID                                                          |
| 凭证       | ECS/ECI 实例 RAM Role 或 RAM 用户 AK/SK                                                             |
| 密钥管理   | 在阿里云控制台或管理流程中创建、轮换和导入密钥                                                      |
| 字符串凭据 | 可选的 `KmsSecretManager`，通过 `CreateSecret`、`PutSecretValue`、`GetSecretValue` 管理通用文本凭据 |

#### 配置

先在目标地域准备已启用的 KMS 实例及密钥别名。实例须启用共享网关访问，运行身份需要对业务密钥具有相应密码操作权限以及
`DescribeKey` 和 RSA 的 `ListKeyVersions` 读取权限。应用默认使用区域公网共享网关，也可显式选择同地域的 VPC
共享网关。参见 [阿里云 SDK 和网关说明](https://www.alibabacloud.com/help/en/kms/key-management-service/developer-reference/classic-kms-sdkclassic-kms-sdk)。

```yaml
loadup:
  kms:
    enabled: true
    binder: aliyun
    aliyun:
      region-id: cn-hangzhou
      credentials:
        type: ecs-ram-role
        # role-name: loadup-kms
      # endpoint: kms-vpc.cn-hangzhou.aliyuncs.com
      connect-timeout: 3s
      read-timeout: 10s
```

业务代码只需传入别名后缀，省略版本时默认为 0，表示使用当前密钥。例如，`new KmsKeyRef("merchant-signing")` 会让 binder 把
`alias/merchant-signing` 直接放入请求的 `KeyId` 字段。应用部署只需配置连接及凭据，无需建立映射表。

##### 访问凭据

使用默认装配时，通过 `loadup.kms.aliyun.credentials.type` 显式选择凭据。

| 类型           | 配置                                                                                                                                           |
|----------------|------------------------------------------------------------------------------------------------------------------------------------------------|
| `ecs-ram-role` | 将 RAM 角色绑定到运行应用的 ECS 或 ECI 实例。可用 `credentials.role-name` 指定角色名。SDK 通过 IMDSv2 获取并刷新临时凭据。                     |
| `access-key`   | 将上例的类型改为 `access-key`，通过部署环境注入 `ALIBABA_CLOUD_ACCESS_KEY_ID` 和 `ALIBABA_CLOUD_ACCESS_KEY_SECRET`。缺少任一值时应用启动失败。 |

应用也可提供一个已配置的 `com.aliyun.kms20160120.Client`
Bean，自行管理凭据。参见阿里云 [KMS 访问凭据配置](https://help.aliyun.com/zh/kms/key-management-service/developer-reference/secrets-manager-client)
和 [Java V2.0 SDK 凭据配置](https://help.aliyun.com/zh/sdk/developer-reference/v2-manage-access-credentials)。

#### 所用 SDK

`kms20160120` 是阿里云 KMS Java SDK V2.0，提供签名、验签、加解密和密钥元数据接口。`alibabacloud-secretsmanager-client-v2` 的
Java 接入入口按 Secret
名称读取及缓存凭据，例如数据库密码。参见 [阿里云 KMS OpenAPI Java SDK](https://www.alibabacloud.com/help/en/kms/key-management-service/developer-reference/install-the-alibaba-cloud-sdk-java)
和 [凭据客户端文档](https://help.aliyun.com/zh/kms/key-management-service/developer-reference/secrets-manager-client)。

设置 `loadup.kms.secrets-enabled=true` 后，binder 使用同一个 `kms20160120` 客户端执行凭据生命周期操作。写入时生成版本
ID，读取时使用 KMS 当前版本 `ACSCurrent`。接入与权限见 [字符串凭据管理](#字符串凭据管理)。

#### 轮换与历史数据

```java
var alias = new KmsKeyRef("merchant-signing");
var signature = kms.sign(alias, KmsSignatureAlgorithm.RSA_SHA256_PKCS1, message);
var signingKey = signature.keyRef();  // 随业务记录可信保存
boolean valid = kms.verify(signingKey, signature, message);
```

RSA 签名需要 `KeyVersionId`。binder 按 alias 查询 RSA 密钥的版本，并将该版本和 alias 传给签名接口。对称加密由 KMS
选择当时的主版本。签名和密文的 `providerVersion()` 返回实际使用的 `keyId` 和 `versionId`。

对称密钥在同一主密钥内轮换后，`kms.decrypt(alias, ciphertext)` 仍能读取旧版本。若 alias 已改绑到另一把对称主密钥，解密时传入原业务记录中可信保存的
`ciphertext.keyRef()`，并保留原密钥及对应权限。

##### RSA 签名密钥轮换

密钥管理流程给当前及保留的 RSA 密钥设置同一标签 `loadup-signing-alias=<alias 后缀>`。例如，`alias/merchant-signing` 对应
`loadup-signing-alias=merchant-signing`。先给新密钥设置标签，再更新 alias。旧密钥保留标签和 Enabled
状态，直到旧签名过期或需要撤销信任。业务运行身份需要 `ListKeys`、`ListResourceTags`、`DescribeKey`、`ListKeyVersions`、
`GetPublicKey` 及所需的签名、验签操作权限。标签修改权限由密钥管理流程持有。

binder 分页查找候选密钥并核对同一记录的完整标签键值和 CMK ID。请求中的指纹只能从这个可信集合选择验签密钥。JWT 的 JWKS
也从同一集合读取公钥。 [ListKeys](https://www.alibabacloud.com/help/en/kms/key-management-service/developer-reference/api-kms-2016-01-20-listkeys) · [ListResourceTags](https://help.aliyun.com/zh/kms/key-management-service/developer-reference/api-kms-2016-01-20-listresourcetags)

Aliyun 使用原生版本引用，公共模型中的整数版本字段为 0。OAuth Server 和请求签名组件在版本 0 模式下按公钥指纹标识签名，由
binder 回查阿里云密钥。旧版 `aliyun:vN:` 密文仍按原始加密上下文解密。只有旧整数编号和签名字节的历史记录，在 alias
改绑后需要从可信档案取得原密钥版本或公钥。

### loadup-components-kms-binder-database

引入 BOM 管理的 `io.github.loadup-cloud:loadup-components-kms-binder-database`，并提供 PostgreSQL JDBC 驱动和指向应用 schema 的数据源。应用按文件 ID 读取一份 PKCS#12，业务代码照常注入 `KmsTemplate`。

#### 能力矩阵

| 能力 | 行为 |
| --- | --- |
| 文件管理 | `DatabaseKmsKeyFiles.importFile` 校验后保存文件，单个文件最大 4 MiB。文件 ID 在停用后仍保留。 |
| 停用 | `retireFile` 逻辑停用指定文件，后续加载失败。已启动的实例继续使用内存中的密钥。 |
| 业务操作 | RSA SHA-256 PKCS#1/PSS 签名、验签及公钥读取；AES-GCM 加解密。 |
| 密钥引用 | KeyStore 别名对应密钥名称，版本为 1。使用相同密钥时可读取 local binder 生成的 `local:v1:` 密文。 |
| 字符串凭据 | `KmsSecretManager` 按名称创建、更新及读取，`kms_secret` 表保存当前密文。 |

#### 首次导入

在目标 schema 执行组件提供的 [PostgreSQL 建表脚本](loadup-components-kms-binder-database/src/main/resources/db/schema/kms_key_file.sql)。准备一份受密码保护的 PKCS#12，RSA 支持 2048、3072 和 4096 位，私钥条目须附证书链。AES 使用 256 位 SecretKeyEntry。文件中的密钥条目共用一个条目密码，推荐使用小写字母、数字、下划线和连字符命名别名。

在有写权限的管理进程中执行以下代码。示例中的 `adminDataSource` 指向目标 schema，两个 `char[]` 密码来自部署的 Secret，两个密码相同时可传入同一数组。

```java
var files = new DatabaseKmsKeyFiles(adminDataSource);
try (var input = Files.newInputStream(Path.of("/run/secrets/payments.p12"))) {
    files.importFile("payments-2026", input, storePassword, keyPassword);
} finally {
    Arrays.fill(storePassword, '\0');
    Arrays.fill(keyPassword, '\0');
}
```

文件 ID 支持 1 至 64 个字母、数字、下划线或连字符。首次导入须在业务应用启动前完成。以相同 ID 再次导入会失败并保留原记录。

#### 业务应用配置

```yaml
loadup:
  kms:
    enabled: true
    binder: database
    database:
      file-id: payments-2026
      key-store-password-env: KMS_KEYSTORE_PASSWORD
      # key-password-env: KMS_KEY_PASSWORD
```

运行身份只需对 `kms_key_file` 有 SELECT 权限。密码配置填写 Spring Environment 属性名。条目密码默认使用文件密码。缺少指定文件或密码、文件无法解析、条目密码错误会导致启动失败。

需要在管理应用中注入 `DatabaseKmsKeyFiles` 时，设置 `loadup.kms.management-enabled=true`，并给管理数据源授予 INSERT 和更新停用时间、更新时间的权限。在管理流程中调用 `files.retireFile("payments-2026")`，首次停用返回 true。

#### 字符串凭据

在目标 schema 执行 [`kms_secret` 建表脚本](loadup-components-kms-binder-database/src/main/resources/db/schema/kms_secret.sql)。使用 Flyway 的应用可将脚本纳入自己的增量迁移。
设置 `loadup.kms.secrets-enabled=true`，并用 `loadup.kms.secret-key-alias` 指定已导入 PKCS#12 中的专用 AES 条目。
为应用身份按需授予 `kms_secret` 的 SELECT、INSERT 和 UPDATE 权限。重启或更换 PKCS#12 文件时，保留原 AES 条目即可继续读取已保存的凭据。

#### 更换文件

以新 ID 导入文件，更新 `file-id` 并重启所有使用该文件的实例。文件 ID 用于选取 Keystore，业务密文和签名里记录的是密钥别名和版本。同名 RSA 签名密钥轮换时，在新 PKCS#12 中用原 alias 保存新私钥，并用 `<alias>.history.<label>` 的受信证书条目保留旧公钥。应用重新加载新文件后可按公钥指纹验签或发布历史公钥。处理旧密文时仍需保留对应的原加密密钥条目。迁移完成后可停用旧文件。紧急撤销时需同时终止或重启持有旧密钥的实例。

### loadup-components-kms-binder-local

坐标：io.github.loadup-cloud:loadup-components-kms-binder-local，版本由 LoadUp BOM 管理；传递引入 kms-api。
显式设置 loadup.kms.enabled=true，binder 默认为 local。应用可独立提供 `KmsTemplate` 或 `KmsSecretManager` Bean。

#### 能力矩阵

| 能力 | 契约 |
| --- | --- |
| 装配 | 应用提供 LocalKmsKeyStore，或显式配置文件加载 |
| 文件加载 | Spring Resource 位置、可配置 KeyStore 类型；默认 PKCS12，只读加载 |
| 密码 | 从指定的 Spring Environment 属性名读取；条目密码默认与仓库密码相同 |
| 加解密 | AES-GCM；保留 local:v1: 格式 |
| 签名验签 | RSA SHA-256 PKCS1/PSS；公钥和元数据读取 |
| 密钥版本 | alias 对应名称，仅版本 1；不支持隐式创建、自动轮换或私钥导出 |
| 字符串凭据 | `KmsSecretManager` 按名称创建、更新及读取，目录中仅保存当前密文 |

#### 文件配置

```yaml
loadup:
  kms:
    enabled: true
    binder: local
    local:
      key-store-location: file:/etc/loadup/keys/authserver.p12
      key-store-type: PKCS12
      key-store-password-env: KMS_KEYSTORE_PASSWORD
      # key-password-env: KMS_KEY_PASSWORD
```

密码值由受控 Secret/环境提供，不放入普通 YAML；key-password-env 未指定时使用仓库密码。
缺少位置、密码或文件，文件损坏或密码错误时启动失败，不创建文件、不生成密钥，也不回写 KeyStore。
应用提供 LocalKmsKeyStore Bean 时不读取上述文件或密码，保留代码装配入口。
密钥的生成、导入和持久化由集成方负责；RSA 私钥条目需证书链，AES 使用 SecretKeyEntry。

AuthServer 可通过 kms-api 复用签名和公钥读取，详见 [AuthServer 接入与轮换](../loadup-components-oauth-server/README.md)。
详细原生 KeyStore 示例及密文边界见 [KMS 接入](#local-binder)。

#### 字符串凭据

在已有 local 配置上启用以下选项，并在 KeyStore 导入对应的专用 AES 条目。

```yaml
loadup:
  kms:
    secrets-enabled: true
    secret-key-alias: credentials
    local:
      secret-directory: /var/lib/loadup/kms-secrets
```

为目录提供持久存储和应用写权限。文件系统需支持文件锁与原子替换。应用重启时使用同一目录和原 AES 密钥，更新值时替换对应密文。

#### 保留历史验签公钥

更换同名 RSA 签名密钥前，将旧证书以 `<alias>.history.<label>` 作为受信证书条目导入新 KeyStore，例如 `payments.history.2026-11`。保留 `payments` 作为当前私钥条目。用新 KeyStore 重启后，binder 按公钥指纹查询和验证新旧签名。证书条目可在旧签名失效后移除。

### loadup-components-kms-binder-openbao

坐标：io.github.loadup-cloud:loadup-components-kms-binder-openbao，版本由 LoadUp BOM 管理。

通过既有 HTTP 组件访问独立 OpenBao Transit，传递引入 kms-api。显式选择 loadup.kms.binder=openbao 并启用 KMS。
endpoint、SSL Bundle、凭证 Provider、输入上限及可选管理身份见 [KMS OpenBao 接入](#openbao-接入)。
组件不部署、初始化或解封 OpenBao。管理身份与业务运行身份分开，管理 Bean 仅在显式启用时创建。

历史公钥来自 Transit 保存的版本，由 `min_decryption_version` 控制可验签的最小版本。版本 0 使用当前密钥签发，binder 按公钥指纹调 Transit 验证允许的历史版本。

### loadup-components-kms-keystore

`loadup-components-kms-keystore` 提供基于已加载 Java KeyStore 的 `KmsTemplate` 实现。Local 和 Database binder 均通过
Maven 传递引入该模块。

#### 能力矩阵

| 能力       | 契约                                                    |
|------------|---------------------------------------------------------|
| 签名与验签 | RSA SHA-256 PKCS#1 v1.5 和 RSA-PSS                      |
| 加解密     | AES-GCM，密文使用 `local:v1:` 格式                      |
| 密钥查询   | KeyStore alias 对应密钥名，支持版本 1、公钥和元数据查询 |
| 密钥加载   | 调用方提供已加载的 KeyStore 和条目密码                  |

接入配置见 [Local binder](#loadup-components-kms-binder-local)
或 [Database binder](#loadup-components-kms-binder-database)。
