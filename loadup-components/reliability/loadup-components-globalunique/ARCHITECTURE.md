# Global Unique 架构

## 业务键与存储

`GlobalUniqueTemplate` 提供同一部署内的幂等声明。组件通过 PostgreSQL 或 MySQL 的 `loadup_global_unique` 表存储声明（使用默认前缀），以 `UNIQUE (biz_type, unique_key)` 作为最终裁决。Database 组件提供 ID 生成及固定 schema，记录按部署隔离。

```mermaid
flowchart TD
    Claim["调用 claim"] --> Record["生成 ID 并填充审计字段"]
    Record --> Insert["按业务唯一键尝试插入"]
    Insert --> Check{"插入是否成功"}
    Check -->|成功| New["首次声明"]
    Check -->|业务键已存在| Existing["读取既有有效记录"]
    Existing -->|有效| Replay["返回重复声明结果"]
    Existing -->|失效或缺失| Error["报告数据完整性异常"]
```

业务类型和唯一键先去除首尾空白，再校验非空和长度上限，分别为 64 和 255 个字符。`bizId` 和 `requestData` 用于诊断，唯一性由业务类型和唯一键决定。运行时 SQL 在 Java 中管理。PostgreSQL 使用 `ON CONFLICT (biz_type, unique_key) DO NOTHING`。MySQL 执行普通插入，
遇到重复键后通过 `FOR SHARE` 读取当前有效业务键，避免在可重复读事务中使用旧快照。只有找到有效业务键才返回重复声明结果，
其他写入错误向调用方传播。

`GlobalUniqueSchema.initialScript` 和运行时 SQL 使用同一份方言及前缀配置，由应用的迁移负责建表。

## 事务边界

组件通过 Spring JDBC 使用 Spring 管理的连接。调用方需将声明与业务写入放入同一事务，才能随业务失败一起撤销。独立调用的声明会单独提交。仓储读取显式过滤 Boolean 逻辑删除标记。

[依赖和表迁移](README.md) · [数据库 schema 与事务](../../data/loadup-components-database/ARCHITECTURE.md)
