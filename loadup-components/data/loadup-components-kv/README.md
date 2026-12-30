# LoadUp Cache Component

以 **Spring Cache 标准门面**（`@Cacheable` / `@CacheEvict` / `@CachePut`）提供缓存能力，
底层中间件（Caffeine / Redis / JetCache）通过 binder 热插拔。业务代码只写 Spring Cache 注解， **不依赖任何 LoadUp 缓存类**
；切换底层实现时业务代码零修改。

## 引入

先引入 `loadup-framework-bom` BOM（版本由 BOM 统一管理），业务模块依赖 api，集成方工程按需加 binder：

```xml
<dependency>
    <groupId>io.github.loadup-cloud</groupId>
    <artifactId>loadup-components-kv-api</artifactId>
</dependency>
<!-- 三选一，与 loadup.cache.type 对应 -->
<dependency>
    <groupId>io.github.loadup-cloud</groupId>
    <artifactId>loadup-components-kv-binder-caffeine</artifactId>
</dependency>
<dependency>
    <groupId>io.github.loadup-cloud</groupId>
    <artifactId>loadup-components-kv-binder-redis</artifactId>
</dependency>
<dependency>
    <groupId>io.github.loadup-cloud</groupId>
    <artifactId>loadup-components-kv-binder-jetcache</artifactId>
</dependency>
```

## 使用

```java
@Cacheable(cacheNames = "product", key = "#id")
public Product getProduct(Long id) { ... }

@CachePut(cacheNames = "product", key = "#id")
public Product updateProduct(Long id, String name) { ... }

@CacheEvict(cacheNames = "product", key = "#id")
public void deleteProduct(Long id) { ... }
```

## 配置

```yaml
loadup:
  cache:
    type: redis                     # caffeine（默认）/ redis / jetcache / none
    default-ttl: 30m                # 默认过期；不配置 = 永不过期
    caches:
      product:
        ttl: 5m
        random-expiration-range: 30s  # 随机过期防雪崩
        allow-null-values: false      # 默认 true
# binder 特有配置
# redis:   loadup.cache.binder.redis.key-prefix
# caffeine: loadup.cache.binder.caffeine.maximum-size
# jetcache: loadup.cache.binder.jetcache.default-cache-type (LOCAL/REMOTE/BOTH)
#           loadup.cache.binder.jetcache.sync-local / penetration-protect / remote-key-prefix
```

## 能力矩阵（契约）

| 能力             | Spring Cache 注解           | caffeine | redis  | jetcache              |
|------------------|-----------------------------|----------|--------|-----------------------|
| 读/写/更新       | `@Cacheable` `@CachePut`    | ✓       | ✓     | ✓                    |
| 失效             | `@CacheEvict`（单键/全清）  | ✓       | ✓     | ✓                    |
| 空值缓存         | `allow-null-values`         | ✓       | ✓     | ✓                    |
| 按 cache 名 TTL  | `loadup.cache.caches.*.ttl` | ✓       | ✓     | ✓                    |
| 随机过期防雪崩   | `random-expiration-range`   | ✓       | ✓     | ✓                    |
| 本地/分布式/多级 | `type`                      | 本地     | 分布式 | 多级（可选同步）      |
| 防击穿/防穿透    | JetCache 特有               | ✗       | ✗     | `penetration-protect` |

> 集成方只承诺 ✓ 的能力；切换 binder 零代码修改的前提是业务只用契约内能力。

## 实现与决策

设计决策、内部结构、序列化选择见 [ARCHITECTURE.md](ARCHITECTURE.md)。

## 许可证

Apache License 2.0 (Apache-2.0)

## 按工件接入

[api](#loadup-components-kv-api) · [binder-caffeine](#loadup-components-kv-binder-caffeine) · [binder-jetcache](#loadup-components-kv-binder-jetcache) · [binder-redis](#loadup-components-kv-binder-redis)

### loadup-components-kv-api

Cache 组件的 facade 模块：启用 Spring Cache 注解（`@EnableCaching`）、承载统一的
`loadup.cache.*` 配置（`type` / `default-ttl` / 按 cache name 的 TTL、空值与随机过期），
并提供跨 binder 共享的 JSON 值编解码器 `CacheJsonCodec` 与防雪崩语义 `RandomExpiration`。

本模块 **不提供手写缓存 CRUD 门面**——业务代码直接使用 Spring Cache 标准注解，底层实现由
`-binder-{caffeine|redis|jetcache}` 提供。Maven 坐标与用法见上层
[loadup-components-kv](README.md)。

#### 接入步骤

在引入 `loadup-framework-bom` BOM 的应用中添加：

```xml
<dependency><groupId>io.github.loadup-cloud</groupId><artifactId>loadup-components-kv-api</artifactId></dependency>
```

通过 `loadup.cache.type` 选择 Caffeine、Redis 或 JetCache；业务层使用 Spring Cache 注解与 CacheManager。
运行时还需在应用侧引入一种对应 binder；仅有接口 jar 不会创建实际后端能力。

#### 配置入口

| 前缀           | 配置类                                                                                                |
|----------------|-------------------------------------------------------------------------------------------------------|
| `loadup.cache` | [`LoadupCacheProperties`](loadup-components-kv-api/src/main/java/io/github/loadup/components/cache/LoadupCacheProperties.java) |

#### 自动装配

- [ `LoadupCacheAutoConfiguration`](loadup-components-kv-api/src/main/java/io/github/loadup/components/cache/autoconfigure/LoadupCacheAutoConfiguration.java)

设计边界与装配路径见 [ARCHITECTURE.md](ARCHITECTURE.md#loadup-components-kv-api-实现)。

### loadup-components-kv-binder-caffeine

基于 Caffeine 的本地 Spring Cache 实现。适合单实例开发和无需跨实例共享缓存的应用。

#### 配置

```yaml
loadup:
  cache:
    type: caffeine
    binder:
      caffeine:
        maximum-size: 10000
```

`caffeine` 是默认缓存类型；`maximum-size` 限制每个缓存实例的条目数。默认 TTL、按缓存名称的 TTL、随机过期和空值策略使用公共的
`loadup.cache.*` 配置，详见 [Cache README](README.md)。内部结构见 [ARCHITECTURE.md](ARCHITECTURE.md#loadup-components-kv-binder-caffeine-实现)。

### loadup-components-kv-binder-jetcache

缓存的具体后端适配模块；由集成方按需引入。

#### 装配与配置

模块提供以下自动配置入口；实际启用条件和配置项以对应类及父模块 README 为准：

- `JetCacheCacheAutoConfiguration`

#### 设计

内部边界、依赖与源码入口见 [ARCHITECTURE.md](ARCHITECTURE.md#loadup-components-kv-binder-jetcache-实现)。

#### 接入步骤

通过 `loadup.cache.type` 选择 Caffeine、Redis 或 JetCache；业务层使用 Spring Cache 注解与 CacheManager。
此 jar 负责接入具体技术实现；业务模块继续面向 API/facade 编程。

#### 最小配置

```yaml
loadup:
  cache:
    type: jetcache
```

同一应用只启用与该值对应的 binder；其他可选项见下方配置类及父模块 README。

#### 配置入口

| 前缀                           | 配置类                                                                                                             |
|--------------------------------|--------------------------------------------------------------------------------------------------------------------|
| `loadup.cache.binder.jetcache` | [`JetCacheCacheProperties`](loadup-components-kv-binder-jetcache/src/main/java/io/github/loadup/components/cache/jetcache/JetCacheCacheProperties.java) |

#### 自动装配

- [ `JetCacheCacheAutoConfiguration`](loadup-components-kv-binder-jetcache/src/main/java/io/github/loadup/components/cache/jetcache/autoconfigure/JetCacheCacheAutoConfiguration.java)
    - 启用条件：
      `@ConditionalOnProperty(prefix = "loadup.cache", name = "type", havingValue = CacheBackendType.JETCACHE)`。

### loadup-components-kv-binder-redis

使用 Spring Data Redis 实现 Spring Cache 的 `CacheManager`。消费工程需要同时选择 `loadup-components-kv-api` 与本
binder，并提供可用的 `RedisConnectionFactory`。

#### 配置

```yaml
loadup:
  cache:
    type: redis
    binder:
      redis:
        key-prefix: 'loadup:cache:'
spring:
  data:
    redis:
      host: localhost
      port: 6379
```

连接地址、认证、Sentinel/Cluster 等连接设置由 Spring Boot 的 `spring.data.redis.*` 和 `RedisConnectionFactory` 管理。
`loadup.cache.binder.redis.key-prefix` 仅控制缓存 key 前缀；TTL、空值和随机过期由公共的 `loadup.cache.*`
配置管理。内部设计见 [ARCHITECTURE.md](ARCHITECTURE.md#loadup-components-kv-binder-redis-实现)。
