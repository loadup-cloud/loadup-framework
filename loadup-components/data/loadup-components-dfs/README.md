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

- [S3](loadup-components-dfs-binder-s3/README.md) 用于标准部署与浏览器直传。
- [Local](loadup-components-dfs-binder-local/README.md) 用于开发、测试或单节点文件系统。
- [Database](loadup-components-dfs-binder-database/README.md) 用于依赖数据库存储的小文件场景。

下载响应实现 `AutoCloseable`。调用方使用 try-with-resources 消费数据流。

## S3 浏览器直传

选择 S3 binder 后，可通过 `DfsDirectUpload` 生成只写临时对象的预签名 PUT，用于单对象或分片直传。
浏览器可访问的公开 S3 地址与服务端地址不同的部署，可设置 `loadup.dfs.binder.s3.presign-endpoint`。
浏览器须使用返回的 URL 和签名请求头，直接将 Blob 作为请求正文。由应用建立会话并负责临时对象的生命周期。
