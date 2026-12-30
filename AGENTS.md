# LoadUp Framework

在 LoadUp 工作区内先读[共享约定](../AGENTS.md)。SDK 通过 loadup-framework-bom 分发。以[组件边界](ARCHITECTURE.md)及各组件能力矩阵为准，公共层不依赖业务 DTO、Pay 专用包或部署平台。

## 组件装配验收

- 优先薄封装标准接口。单实现用独立 JAR。多实现互斥时业务只依赖 api 和 XxxTemplate，宿主选 binder 与 binder-type，`@ConditionalOnSingleCandidate` 只在唯一候选时创建 Template。核对无候选、单候选和歧义场景。
- 多 Provider 共存时由 engine 注入列表路由，存储 SPI 可选，JDBC 放独立 store。移除存储实现后引擎仍无数据库依赖。新增后端同步 BOM、自动配置导入及 README 能力矩阵。
- AutoConfiguration.imports 注册的类放 autoconfigure，普通配置和属性放 config。排序优先 before/after 类引用，仅对编译期不可见的可选集成用 beforeName/afterName，不为排序引入实现依赖。
- Commons 循环依赖按 Maven 工件判定，容器测试命名覆盖启动器类路径之外的测试源码。WebMVC 错误适配保留在 HTTP 层。Spotless 独立于 Maven 生命周期，格式证据取 spotless:check 或 spotless.sh check。

## 组件专项验收

- Task、Sequence 的编程建表模板与版本化迁移在默认和自定义前缀下语义一致。Scheduler 的本地定时或 PowerJob binder 只分派已注册扫描器，不能为每条业务记录创建远端作业或用 @Async 计时。
- PowerJob 集成仅在 scheduler-binder-powerjob，沿用原生 BasicProcessor、TaskContext、ProcessResult、PowerJobClient 和 worker/client 配置。每次处理隔离 ScopedValue，共享 Observation，指标仅 processor/outcome。身份从持久化记录重建。测试不下载或启动 Server，真实平台单独验收。
- [Dubbo binder](loadup-components/integration/loadup-components-rpc/README.md#loadup-components-rpc-binder-dubbo) 保持可选及网络隔离，exp-only 信任模型不能用于 HTTP。
- 站点同步用 `python3 ../tools/doc-sync-agent.py` 的 `--module <reactor-path>` 或 `--repo <repo>` 限定范围，--apply 写入，--check 核对差异。
