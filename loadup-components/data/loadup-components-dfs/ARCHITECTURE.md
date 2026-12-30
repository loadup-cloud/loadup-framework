# DFS 架构

## 运行时装配

```mermaid
flowchart LR
    App["File 模块或业务代码"] --> API["DfsTemplate"]
    Config["binder-type"] -.-> API
    API --> Local["Local 实现与文件系统"]
    API --> S3["S3 实现与对象存储"]
    API --> DB["Database 实现与 dfs_file"]
```

每个 binder 直接实现并注册 `DfsTemplate`，通过 `loadup.dfs.binder-type` 控制生效。配置在共享的 `DfsAutoConfiguration` 之前加载，File 等可选消费者在共享装配点之后检查 Bean。

S3 binder 管理 AWS SDK 的 `S3Client` 和 `S3Presigner`，通过对象元数据记录文件名和用户数据，提供预签名 GET 与分片操作。通过 endpoint 和 path-style 参数可连接兼容服务。Local binder 将文件和旁车元数据分别写在根目录下。Database binder 使用 Spring JDBC 在 `dfs_file` 保存内容、JSON 元数据和审计字段，适合过渡期小文件。

公开契约使用组件自身的请求、响应和能力接口。binder 持有底层客户端，下载响应负责关闭数据流，由调用方在读取结束后关闭。

## 分层与调用路径

S3 承担标准部署的对象存储、浏览器直传和归档。Local 与 Database 提供基础 `DfsTemplate` 能力，宿主分别装配。

```text
loadup-components-dfs
  └─ loadup-components-dfs-api
  └─ loadup-components-dfs-binder-database
  └─ loadup-components-dfs-binder-local
  └─ loadup-components-dfs-binder-s3
```

聚合 POM 组织模块与版本，运行时依赖由子模块决定。
各 binder 在自己的 `src/test` 中验证存储行为；本地 binder 也覆盖 DFS 服务契约。
数据库和 S3 集成测试分别通过 Testcontainers 启动 PostgreSQL 和 LocalStack。

## 设计取舍

聚合层只表达模块组合和依赖方向，实际能力由选定的子模块提供。

集成方式与配置示例见 [README.md](README.md)。

## S3 临时直传

`DfsDirectUpload` 是 S3 binder 提供的可选接口。签名的对象键由 binder 生成，只能位于 `<key-prefix>/temp/<token>`。
普通 PUT 签名使用条件写入，分片签名绑定 S3 Upload ID、片号和长度。服务端核对 S3 分片目录中的片号、大小与 ETag，
再完成分片上传。业务归档使用带源对象 ETag 条件的 S3 服务端复制，目的键固定为
`<key-prefix>/resources/<reference-type>/<reference-id>/<token>`。保留源对象直到其上传会话过期并经过清理缓冲。

普通上传由 binder 分配对象 ID，在写入前调用 `reserve(provider, fileId)`。回调失败必须停止写入。File 模块用该回调独立保存上传意图。自定义 binder 必须实现双参数 upload 并与宿主一同升级。

## 工件边界与实现

### loadup-components-dfs-api 实现

[`DfsTemplate`](loadup-components-dfs-api/src/main/java/io/github/loadup/components/dfs/DfsTemplate.java) 是业务调用与 binder 实现共用的接口。基础契约包含上传、下载、删除、存在性查询和元数据读取。预签名和分片上传由支持该能力的 binder 实现，默认抛出 `UnsupportedOperationException`。

#### 装配规则

新增 binder 在自己的 `AutoConfiguration.imports` 注册配置，以 `loadup.dfs.binder-type` 匹配自己的标识，并在应用尚未提供 `DfsTemplate` 时创建一个 Bean。binder auto-configuration 声明 `before = DfsAutoConfiguration.class`。

[`DfsAutoConfiguration`](loadup-components-dfs-api/src/main/java/io/github/loadup/components/dfs/autoconfigure/DfsAutoConfiguration.java) 提供公共排序点。File 等可选消费者在此之后判断 `DfsTemplate` 是否存在。业务模块和 API 均可以通过 `DfsTemplate` 接入新增 binder。

集成方式见 [README.md](README.md#loadup-components-dfs-api)。

### loadup-components-dfs-binder-database 实现

- [ `DatabaseDfsAutoConfiguration`](loadup-components-dfs-binder-database/src/main/java/io/github/loadup/components/dfs/database/autoconfigure/DatabaseDfsAutoConfiguration.java)
- [`DatabaseDfsTemplate`](loadup-components-dfs-binder-database/src/main/java/io/github/loadup/components/dfs/database/DatabaseDfsTemplate.java)

`DatabaseDfsTemplate` 直接实现 `DfsTemplate`，通过 PostgreSQL 读写文件内容和元数据。

#### 装配规则

- `DatabaseDfsAutoConfiguration` 在以下条件下生效
    - `@ConditionalOnClass({NamedParameterJdbcTemplate.class, ObjectMapper.class})`
    - `@ConditionalOnProperty(prefix = "loadup.dfs", name = "binder-type", havingValue = "database")`
    - `@ConditionalOnMissingBean(DfsTemplate.class)`

#### 扩展契约

- `DatabaseDfsTemplate` 通过参数化 SQL 读取和写入 `dfs_file`，删除操作直接删除记录。

#### 默认时区

日期默认使用 JVM 系统本地时区；无偏移日期按本地时区解释，显式偏移和 epoch 时间保持绝对时间语义。

### loadup-components-dfs-binder-local 实现

- [ `LocalDfsAutoConfiguration`](loadup-components-dfs-binder-local/src/main/java/io/github/loadup/components/dfs/local/autoconfigure/LocalDfsAutoConfiguration.java)
- [`LocalDfsTemplate`](loadup-components-dfs-binder-local/src/main/java/io/github/loadup/components/dfs/local/LocalDfsTemplate.java)

`LocalDfsTemplate` 直接实现 `DfsTemplate`，处理本地文件和元数据。

#### 装配规则

- `LocalDfsAutoConfiguration` 在以下条件下生效
    - `@ConditionalOnProperty(prefix = "loadup.dfs", name = "binder-type", havingValue = "local", matchIfMissing = true)`
    - `@ConditionalOnMissingBean(DfsTemplate.class)`

#### 配置归属

- [`LocalDfsProperties`](loadup-components-dfs-binder-local/src/main/java/io/github/loadup/components/dfs/local/LocalDfsProperties.java) 绑定
  `loadup.dfs.binder.local`。

### loadup-components-dfs-binder-s3 实现

- [`S3DfsAutoConfiguration`](loadup-components-dfs-binder-s3/src/main/java/io/github/loadup/components/dfs/s3/autoconfigure/S3DfsAutoConfiguration.java)
- [`S3DfsTemplate`](loadup-components-dfs-binder-s3/src/main/java/io/github/loadup/components/dfs/s3/S3DfsTemplate.java)

`S3DfsTemplate` 直接实现 `DfsTemplate`，通过 S3 客户端提供对象操作、预签名和分片上传。

#### 装配规则

- `S3DfsAutoConfiguration` 在以下条件下生效
    - `@ConditionalOnClass(S3Client.class)`
    - `@ConditionalOnProperty(prefix = "loadup.dfs", name = "binder-type", havingValue = "s3")`
    - `@ConditionalOnMissingBean(DfsTemplate.class)`

#### 配置归属

- [`S3DfsProperties`](loadup-components-dfs-binder-s3/src/main/java/io/github/loadup/components/dfs/s3/S3DfsProperties.java) 绑定
  `loadup.dfs.binder.s3`。
