# LoadUp DFS 接入手册

应用通过 `DfsTemplate` 上传、读取与删除对象。S3 是标准部署选项，由宿主配置对应 binder 和对象存储。

[架构设计](ARCHITECTURE.md)

## Maven 依赖

导入 Framework BOM，添加 `loadup-components-dfs-api` 和一个 binder。以下示例使用 S3。

```xml
<dependency>
  <groupId>io.github.loadup-cloud</groupId>
  <artifactId>loadup-components-dfs-api</artifactId>
</dependency>
<dependency>
  <groupId>io.github.loadup-cloud</groupId>
  <artifactId>loadup-components-dfs-binder-s3</artifactId>
</dependency>
```

## 配置

通过 `loadup.dfs.binder-type` 选择 `local`、`s3` 或 `database`。自定义 binder 声明自己的标识，后端配置位于 `loadup.dfs.binder.<type>`。

```yaml
loadup:
  dfs:
    binder-type: s3
    binder.s3.bucket: loadup-files
    binder.s3.region: us-east-1
```

## 能力矩阵

| 能力 | S3 | Local | Database |
|---|---|---|---|
| 上传、下载、删除、存在性检查、元数据 | ✓ | ✓ | ✓ |
| 元数据跨进程重启保留 | ✓ | ✓ | ✓ |
| 预签名下载 | ✓ | — | — |
| 浏览器临时直传及分片 | ✓ | — | — |
| S3 服务端复制归档 | ✓ | — | — |

- [S3](#loadup-components-dfs-binder-s3) 用于标准部署与浏览器直传。
- [Local](#loadup-components-dfs-binder-local) 用于开发、测试或单节点文件系统。
- [Database](#loadup-components-dfs-binder-database) 用于依赖数据库存储的小文件场景。

下载响应实现 `AutoCloseable`。调用方使用 try-with-resources 消费数据流。

## S3 浏览器直传

选择 S3 binder 后，可通过 `DfsDirectUpload` 生成只写临时对象的预签名 PUT，用于单对象或分片直传。
浏览器可访问的公开 S3 地址与服务端地址不同的部署，可设置 `loadup.dfs.binder.s3.presign-endpoint`。
浏览器须使用返回的 URL 和签名请求头，直接将 Blob 作为请求正文。由应用建立会话并负责临时对象的生命周期。

## 按工件接入

[api](#loadup-components-dfs-api) · [binder-database](#loadup-components-dfs-binder-database) · [binder-local](#loadup-components-dfs-binder-local) · [binder-s3](#loadup-components-dfs-binder-s3)

### loadup-components-dfs-api

API 提供 `DfsTemplate` 和 `io.github.loadup.components.dfs.model` 下的不可变文件模型。公共能力包括对象的上传、下载、删除和元数据。预签名下载与分片上传由支持这些能力的 binder 提供，其他 binder 调用相应接口时报告 `UnsupportedOperationException`。

#### 接入步骤

在引入 `loadup-framework-bom` BOM 的应用中添加：

```xml
<dependency><groupId>io.github.loadup-cloud</groupId><artifactId>loadup-components-dfs-api</artifactId></dependency>
```

通过 `loadup.dfs.binder-type` 选择 local、s3 或 database；业务层注入 `DfsTemplate`。
运行时还需在应用侧引入一种对应 binder；仅有接口 jar 不会创建实际后端能力。

#### 对外契约

- [`DfsTemplate`](loadup-components-dfs-api/src/main/java/io/github/loadup/components/dfs/DfsTemplate.java)

业务代码注入 `DfsTemplate` 后，可调用 `upload(FileUploadRequest)`、`download(fileId)`、
`getMetadata(fileId)` 和 `delete(fileId)`。需要临时下载链接或分片上传时，先确认所选 binder
支持对应能力；当前能力差异见父模块 [README](README.md)。

#### 自动装配

各 binder 按 `loadup.dfs.binder-type` 匹配并注册 `DfsTemplate`。应用可自行提供一个 `DfsTemplate` Bean。

设计与装配路径见 [ARCHITECTURE.md](ARCHITECTURE.md#loadup-components-dfs-api-实现)。

### loadup-components-dfs-binder-database

Database binder 适用于对象存储接入前的过渡期小文件场景。Flyway 初始化 PostgreSQL 的 `dfs_file` 表，Spring JDBC 将文件内容写入 `BYTEA`，将 JSON 元数据写为文本。预签名和分片相关能力见 [DFS 能力矩阵](#能力矩阵)。

#### 接入步骤

在引入 `loadup-framework-bom` BOM 的应用中添加：

```xml
<dependency><groupId>io.github.loadup-cloud</groupId><artifactId>loadup-components-dfs-binder-database</artifactId></dependency>
```

将 `loadup.dfs.binder-type` 设为 `database`，业务层注入 `DfsTemplate`。文件记录的主键由 `IdGenerator` 分配。使用默认 `BusinessIdGenerator` 时，在同一 schema 中按 [Database 组件说明](../loadup-components-database/README.md#业务-id-与序列) 创建号段表。
此 jar 负责接入具体技术实现；业务模块继续面向 API/facade 编程。

#### 对外契约

- [`DatabaseDfsTemplate`](loadup-components-dfs-binder-database/src/main/java/io/github/loadup/components/dfs/database/DatabaseDfsTemplate.java)实现 `DfsTemplate`。
- [`DfsFileInsert`](loadup-components-dfs-binder-database/src/main/java/io/github/loadup/components/dfs/database/dataobject/DfsFileInsert.java)映射 `dfs_file` 表。

#### 自动装配

- [ `DatabaseDfsAutoConfiguration`](loadup-components-dfs-binder-database/src/main/java/io/github/loadup/components/dfs/database/autoconfigure/DatabaseDfsAutoConfiguration.java)
    - 启用条件：`@ConditionalOnProperty(prefix = "loadup.dfs", name = "binder-type", havingValue = "database")`。

设计边界与装配路径见 [ARCHITECTURE.md](ARCHITECTURE.md#loadup-components-dfs-binder-database-实现)。

#### 最小配置

```yaml
loadup:
  dfs:
    binder-type: database
```

同一应用启用与该值对应的 binder。其他后端见 [DFS 接入](README.md)。

#### 默认时区

日期默认使用 JVM 系统本地时区；无偏移日期按本地时区解释，显式偏移和 epoch 时间保持绝对时间语义。

### loadup-components-dfs-binder-local

本地文件 binder 适用于开发、测试和单节点部署。运行用户需要对存储根目录有读写权限。

```xml
<dependency>
  <groupId>io.github.loadup-cloud</groupId>
  <artifactId>loadup-components-dfs-binder-local</artifactId>
</dependency>
```

```yaml
loadup:
  dfs:
    binder-type: local
    binder.local.base-path: /var/lib/loadup-dfs
```

文件内容位于 `<base-path>/objects`，持久化元数据位于 `<base-path>/metadata`。部署时将这两个目录放在应用可见的持久化文件系统。通过 `DfsTemplate` 读取内容，预签名与分片能力见 [DFS 能力矩阵](#能力矩阵)。

### loadup-components-dfs-binder-s3

用于 AWS S3 或 MinIO、OSS、COS、LocalStack 等 S3 兼容服务。应用从环境或部署机密读取凭证。

```xml
<dependency>
  <groupId>io.github.loadup-cloud</groupId>
  <artifactId>loadup-components-dfs-binder-s3</artifactId>
</dependency>
```

```yaml
loadup:
  dfs:
    binder-type: s3
    binder.s3.bucket: loadup-files
    binder.s3.region: us-east-1
    binder.s3.endpoint: https://s3.amazonaws.com
    binder.s3.access-key: ${AWS_ACCESS_KEY_ID}
    binder.s3.secret-key: ${AWS_SECRET_ACCESS_KEY}
    binder.s3.path-style-access-enabled: false
```

提前准备 bucket 和访问权限。开发可用 `create-bucket` 初始化 bucket，兼容服务按需调整 endpoint 和 path-style。文件名和自定义数据写入对象元数据。应用可按 [DFS API](#loadup-components-dfs-api) 请求预签名 GET URL，或发起、上传、完成和取消分片会话。
