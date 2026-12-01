# LoadUp Components Global Unique

基于 PostgreSQL 或 MySQL 唯一索引的租户级幂等声明组件；单一 jar 随应用部署，业务侧只注入 `GlobalUniqueTemplate`。

## 引入

```xml
<dependency>
    <groupId>io.github.loadup-cloud</groupId>
    <artifactId>loadup-components-globalunique</artifactId>
</dependency>
```

## 使用

```java
@Transactional
public void createOrder(OrderCreateCommand command) {
    var claim = new GlobalUniqueClaim("ORDER_CREATE", command.orderNo(), command.orderNo(), null);
    if (!globalUniqueTemplate.claim(claim)) {
        return;
    }
    // Business writes must use the same transaction.
}
```

## 配置

```yaml
loadup:
  global-unique:
    enabled: true
    table-prefix: "loadup_"
  database:
    schema: loadup_payment  # fixed business schema
spring:
  flyway:
    locations: classpath:db/migration/pay/{vendor}/merchantcenter
```

API 在本部署范围内声明幂等键；数据库唯一维度为 `biz_type + unique_key`，不含 `tenant_id`。一套部署只服务一个租户并固定使用
`loadup.database.schema`，因此幂等记录天然只属于该部署。组件显式设置
ID、审计时间和删除标记。数据库隔离现状见 [database README](../../data/loadup-components-database/README.md)。

## 建表与前缀

GlobalUnique 从 JDBC 连接元数据识别 PostgreSQL 或 MySQL。MySQL 使用 8.0.17 及以上版本和 InnoDB。MySQL 部署将 JDBC URL 指向
`loadup.database.schema` 指定的数据库，并设置 `loadup.database.sequence.enabled=false`，通过应用提供的 `IdGenerator`
Bean 生成 ID。

`table-prefix` 默认为 `loadup_`，对应 `loadup_global_unique`。配置空字符串使用无前缀的 `global_unique`。非空前缀以小写字母开头，只使用小写字母、数字和下划线，最多 35 个字符。
配置 `ops_` 后，运行时查询使用 `ops_global_unique`。应用可在初始迁移中使用同一份绑定后的配置生成建表脚本：

```java
ScriptUtils.executeSqlScript(connection, GlobalUniqueSchema.initialScript(globalUniqueProperties));
```

该入口为表和索引使用同一前缀。直接执行原始 SQL 文件使用默认前缀 `loadup_`。已有 `global_unique` 的应用升级时，可显式设置
`table-prefix: ""` 继续使用原表，或在切换应用配置的同次发布中通过版本化迁移重命名原表及索引，以保留幂等记录。

## 能力矩阵

| 能力                           | 支持                     |
|--------------------------------|--------------------------|
| 当前 schema 内并发幂等         | ✓ PostgreSQL / MySQL 唯一索引 |
| 业务元数据、请求快照、记录查询 | ✓                       |
| 事务回滚后重试                 | ✓ 同一 Spring 事务      |
| ID、审计、逻辑删除             | ✓ 注入 IdGenerator，组件写入审计字段 |
| 过期、自动归档、缓存           | ✗ 由业务维护            |
