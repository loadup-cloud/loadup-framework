# KV 缓存架构

## 1. 设计定位

LoadUp Cache 的 facade 就是 **Spring Cache 标准门面**：业务代码只用 `@Cacheable` /
`@CacheEvict` / `@CachePut`，不 import 任何 LoadUp 缓存类。LoadUp 只补三类 Spring Cache
表达不了的增量： **按 cache name 的 TTL、空值缓存开关、随机过期（防雪崩）**。底层中间件
（Caffeine / Redis / JetCache）全部以 binder 形式提供，集成方通过 pom 依赖 + 一个配置项切换，
业务代码零修改。

## 2. 架构图

```mermaid
flowchart TD
    Business["业务缓存注解"] --> Cache["Spring Cache"]
    Settings["KV API 的统一配置与 TTL 规则"] --> Cache
    Cache --> Caffeine["Caffeine · 进程内"]
    Cache --> Redis["Redis · 共享缓存"]
    Cache --> JetCache["JetCache · 可选多级缓存"]
```

- `loadup.cache.type` 与 binder 自动配置的 `@ConditionalOnProperty` 绑定：classpath 上有哪个
  binder jar，配成对应 type 即生效（caffeine 为 `matchIfMissing` 默认）。
- 三个 binder 均注册 `@ConditionalOnMissingBean(CacheManager.class)`，集成方想完全接管时
  可自定义 `CacheManager` 覆盖。

## 3. 关键设计决策

### 3.1 序列化：JSON + `@class` 类型标记（弃用 JDK 序列化）

统一采用 **JSON 序列化**，实现为共享的 `CacheJsonCodec`（api 模块）：

- JDK 序列化的缺陷：要求所有缓存对象实现 `Serializable`；本项目 DTO 强制使用 Java `record`
  （不可序列化）；载荷大（含类元数据）；反序列化是安全攻击面。
- JSON 方案：业务类型保持普通 record/POJO；写值时用应用 `ObjectMapper` 的副本（不改全局
  mapper）并启用 `activateDefaultTypingAsProperty(NON_FINAL_AND_RECORDS, "@class")`，读回时恢复具体类型
  （final record 也能往返）。由于缓存 API 必须支持集成方任意业务类型，codec 使用允许所有子类型的
  显式校验器；因此缓存数据必须来自可信存储，不能将不可信 JSON 直接交给该 codec 反序列化。
- Spring Cache 的 null 值标记 `NullValue` 是空 bean，Jackson 默认无法序列化；codec 内注册
  专用 `NullValueSerializer`，写出 `{"@class":"..."}`、读回仍是 `NullValue`，与 Spring Data
  Redis 的 `GenericJacksonJsonRedisSerializer` null-value 行为一致。
- Redis binder 直接复用 codec 的 typed mapper 构造 `GenericJacksonJsonRedisSerializer`
  （注意：必须传带类型标记的 mapper，否则 `@class` 不生效、具体类型退化为 Map）。

### 3.2 Redis binder：同步写保证 Spring Cache 契约

Spring Data Redis 4.x 在 Lettuce（同时实现同步/响应式工厂）下默认启用 **异步写**：
`put` / `evict` / `clear` 变成 fire-and-forget，`@CachePut` 后立即 `@Cacheable` 读可能读到旧值，
`clear()` 后立刻读也可能命中残留。binder 显式构造 `RedisCacheWriter.create(connectionFactory,
c -> c.immediateWrites(true))` 恢复同步语义，保证"写后立即可读"。

### 3.3 JetCache binder：薄适配，不引入注解体系

- 不用 JetCache 自己的 `@Cached` 注解体系，只把它当底层引擎：`JetCacheSpringCacheManager`
  按 cache name 生成 `QuickConfig`，`JetCacheSpringCache` 实现 Spring `Cache` 接口
  （`get(key, Callable)` 走 JetCache `computeIfAbsent`）。
- 远程 key 设计：`<remoteKeyPrefix><cacheName>::<key>`（keyConvertor 加 `::` 前缀、远程层加
  全局前缀），`clear()` 用 SCAN 匹配 `loadup:cache:<name>::*` 批量删除。
- 远程层仅当 classpath 存在 `RedisConnectionFactory` 时装配 → LOCAL 模式不依赖 Redis。
- 本地层默认 Caffeine，`sync-local` 开启时本地失效会推送到远程通道，多实例本地缓存一致。

### 3.4 防雪崩：统一随机过期语义

`RandomExpiration.apply(base, range)` 是三个 binder 共用的 TTL 抖动算法
（`base + random[0, range]`）。Caffeine 用 `Expiry`、Redis 用 `RedisCacheWriter.TtlFunction`、
JetCache 用每次写入的 `expire` 参数，保证同一配置在不同底层行为一致。

## 4. 扩展点：新增 binder

1. 新建 `loadup-components-kv-binder-{impl}`，只依赖 `-api`；
2. 提供 `CacheManager` bean + `@ConditionalOnProperty(prefix="loadup.cache", name="type",
   havingValue="{type}")`，并在 `META-INF/spring/...AutoConfiguration.imports` 注册；
3. TTL / 空值 / 随机过期必须复用 api 的 `LoadupCacheProperties` 与 `RandomExpiration`；
4. 在 binder 的 `src/test` 中运行同一套缓存契约测试。

## 5. 反绕过契约（防止直接对接中间件）

| 约束                           | 执行方式                                                                           |
|--------------------------------|------------------------------------------------------------------------------------|
| 业务模块只依赖 `-kv-api`    | binder 由集成方工程选定；BOM 单点管理版本                                           |
| 业务代码只用 Spring Cache 注解 | `CacheJsonCodec` / JetCache 适配不暴露给业务；API 层不提供手写 CRUD 门面           |
| 切 binder 零代码修改           | `AbstractCacheBinderIT` 同一业务服务在 caffeine/redis/jetcache 上跑同一套用例      |
| 中间件 API 不泄漏              | binder 的配置走 `loadup.cache.*` / `loadup.cache.binder.*`，不要求业务感知实现细节 |

## 6. 测试

通用配置与过期策略测试放在 Cache API；后端契约与集成测试放在各自 binder。

- `AbstractCacheBinderIT`：统一契约（读/写/失效/全清/空值/TTL/随机过期 + CacheManager 类型断言）。
- `CaffeineCacheIT` / `RedisCacheIT`（Testcontainers Redis）/ `JetCacheLocalCacheIT` /
  `JetCacheBothCacheIT`（Testcontainers Redis，BOTH 多级）。
- `RandomExpirationTest`：抖动边界与语义。

## 工件边界与实现

### loadup-components-kv-api 实现

- [ `LoadupCacheAutoConfiguration`](loadup-components-kv-api/src/main/java/io/github/loadup/components/cache/autoconfigure/LoadupCacheAutoConfiguration.java)

Spring Cache 调用进入当前 `CacheManager`，由选中的 binder 处理缓存读写；切换后端不改变业务调用。

```text
业务调用 → CacheManager → SPI/领域契约 → 运行时实现
```

接口模块固定业务侧依赖方向；实现与基础设施通过独立模块接入。

#### 装配规则

- `LoadupCacheAutoConfiguration` 在以下条件下生效
    - `@ConditionalOnClass(CacheManager.class)`

#### 配置归属

- [`LoadupCacheProperties`](loadup-components-kv-api/src/main/java/io/github/loadup/components/cache/LoadupCacheProperties.java) 绑定
  `loadup.cache`。

### loadup-components-kv-binder-caffeine 实现

- [ `CaffeineCacheAutoConfiguration`](loadup-components-kv-binder-caffeine/src/main/java/io/github/loadup/components/cache/caffeine/autoconfigure/CaffeineCacheAutoConfiguration.java)

Spring Cache 调用进入当前 `CacheManager`，由选中的 binder 处理缓存读写；切换后端不改变业务调用。

#### 装配规则

- `CaffeineCacheAutoConfiguration` 在以下条件下生效
    - `@ConditionalOnClass(Caffeine.class)`
    - `@ConditionalOnProperty( prefix = "loadup.cache", name = "type", havingValue = CacheBackendType.CAFFEINE, matchIfMissing = true)`
    - `@ConditionalOnMissingBean(CacheManager.class)`

#### 配置归属

- [`CaffeineCacheProperties`](loadup-components-kv-binder-caffeine/src/main/java/io/github/loadup/components/cache/caffeine/CaffeineCacheProperties.java) 绑定
  `loadup.cache.binder.caffeine`。

### loadup-components-kv-binder-jetcache 实现

- [ `JetCacheCacheAutoConfiguration`](loadup-components-kv-binder-jetcache/src/main/java/io/github/loadup/components/cache/jetcache/autoconfigure/JetCacheCacheAutoConfiguration.java)

Spring Cache 调用进入当前 `CacheManager`，由选中的 binder 处理缓存读写；切换后端不改变业务调用。

#### 装配规则

- `JetCacheCacheAutoConfiguration` 在以下条件下生效
    - `@ConditionalOnClass({SimpleCacheManager.class, CacheBuilderTemplate.class})`
    - `@ConditionalOnProperty(prefix = "loadup.cache", name = "type", havingValue = CacheBackendType.JETCACHE)`
    - `@ConditionalOnMissingBean(com.alicp.jetcache.CacheManager.class)`
    - `@ConditionalOnMissingBean(CacheManager.class)`

#### 配置归属

- [`JetCacheCacheProperties`](loadup-components-kv-binder-jetcache/src/main/java/io/github/loadup/components/cache/jetcache/JetCacheCacheProperties.java) 绑定
  `loadup.cache.binder.jetcache`。

#### Spring Cache 加载与生命周期

配置的缓存名称在 Spring CacheManager 初始化阶段注册，避免提前预热后被初始化流程覆盖。显式预热遵循同一缓存创建规则。

带 loader 的读取将 JetCache 包装的 Spring `Cache.ValueRetrievalException` 恢复为原异常，保留 loader 和原始 cause；其他
JetCache 异常继续按后端异常传播。真实 Redis 与本地缓存集成测试分别验证加载、过期及预热行为。

### loadup-components-kv-binder-redis 实现

`RedisCacheAutoConfiguration` 在 `loadup.cache.type=redis` 且 Redis 类可用时创建 Spring Data Redis `RedisCacheManager`
。它复用应用现有 `RedisConnectionFactory`，不自行创建第二套连接配置，因此旧的 `loadup.cache.redis.host/port` 配置不生效。

值序列化使用基于共享 Jackson 配置的 JSON codec，key 使用字符串序列化；默认 key 前缀由
`loadup.cache.binder.redis.key-prefix` 控制。公共 `LoadupCacheProperties` 决定默认 TTL、每个 cache 的 TTL、随机过期范围与空值策略。其他
binder 由不同模块实现，应用选择一个与 `loadup.cache.type` 匹配的 binder。

缓存连接和可用性由消费应用负责；Redis 服务异常会按 Spring Data Redis 的异常语义向调用方传播。上层业务通过标准 Spring Cache
API 使用，不依赖本模块类型。

Spring Cache 调用进入当前 `CacheManager`，由选中的 binder 处理缓存读写；切换后端不改变业务调用。

#### 装配规则

- `RedisCacheAutoConfiguration` 在以下条件下生效
    - `@ConditionalOnClass({RedisCacheManager.class, RedisConnectionFactory.class})`
    - `@ConditionalOnProperty(prefix = "loadup.cache", name = "type", havingValue = CacheBackendType.REDIS)`
    - `@ConditionalOnMissingBean(CacheManager.class)`

#### 配置归属

- [`RedisCacheProperties`](loadup-components-kv-binder-redis/src/main/java/io/github/loadup/components/cache/redis/RedisCacheProperties.java) 绑定
  `loadup.cache.binder.redis`。
