# ConfigCenter 架构

ConfigCenter 采用单后端模式。API 定义 `ConfigCenterTemplate`、`ConfigCenterProvider` 和 `@DynamicConfig`。各 binder 按 `loadup.configcenter.binder-type` 装配 Provider，并持有底层 SDK 或 OpenAPI 客户端的生命周期。API 自动配置在存在唯一 Provider 时装配默认 Template 和注解处理器。

Template 委托 Provider 处理查询和发布。注解处理器和 Template 通过同一个 Provider 注册独立订阅，Provider 返回单个订阅的解除操作。Template 保存程序化订阅，Spring bean 的销毁回调清理注解订阅。

## 查询与变更分派

```mermaid
sequenceDiagram
    participant App as 应用 Bean
    participant API as Template 或注解处理器
    participant Binder as 活跃 Provider
    participant Backend as 配置后端
    App->>API: 查询配置或注册订阅
    API->>Binder: 委托后端操作
    Binder->>Backend: 读取快照并按后端机制监听
    Backend-->>Binder: 快照或变更信号
    Binder-->>API: 已更新的配置值
    API-->>App: 返回值或执行回调
    App->>API: 关闭订阅或销毁 Bean
    API->>Binder: 解除对应订阅
```

XXL-Conf 用官方 OpenAPI 做查键、查值和长轮询。收到变更信号后批量重查当前订阅键，等待超时和重连期间也会重新对比。Nacos 将一个 `dataId + group` 文档转换为键值快照，用 SDK 订阅刷新。Apollo 用 SDK 订阅已发布配置，可选的 Portal OpenAPI 负责编辑和发布。

## 工件边界与实现

### loadup-components-configcenter-api 实现

`ConfigCenterAutoConfiguration` 在存在唯一 `ConfigCenterProvider` 时装配默认 `ConfigCenterTemplate` 和注解处理器。自定义 Template 可覆盖默认实现，注解处理器仍通过活跃 Provider 注册订阅。

`ConfigCenterProvider.subscribe` 返回单个订阅的解除操作。注解处理器在 bean 销毁时解除对应订阅，Template 只管理通过自身登记的订阅。缺失配置和配置删除统一表示为 `null`，Template 和注解处理器分别应用调用方提供的默认值。查询失败由 Provider 报错，程序化发布以布尔值报告结果。

### loadup-components-configcenter-binder-apollo 实现

`ApolloConfigCenterAutoConfiguration` 在 `binder-type=apollo` 时创建 Provider。Apollo SDK 提供已发布的配置查询和监听，销毁 Provider 时移除 SDK 回调。启用 Portal 凭证后，`setConfig` 和 `removeConfig` 通过 Apollo OpenAPI SDK 编辑配置，并提交 namespace 发布。应用通过 Apollo SDK 的发布通知取得变更。

### loadup-components-configcenter-binder-nacos 实现

`NacosConfigCenterAutoConfiguration` 在 `binder-type=nacos` 时创建 Provider。Provider 用 SDK 获取初始文档并注册一个监听器，将文档变更分发给对应键的订阅者。Bean 销毁时解除 SDK 监听并停止客户端。

写入和删除按整个配置文档进行。Provider 读取最新内容与 MD5，根据键修改文档，并调用 SDK 的 CAS 发布。写操作的返回值反映提交结果，读取快照和回调随 SDK 通知更新。

### loadup-components-configcenter-binder-xxl-conf 实现

`XxlConfConfigCenterAutoConfiguration` 在 `binder-type=xxl-conf` 时创建 Provider。Provider 使用应用和环境限定 OpenAPI
请求范围，用访问令牌认证。

单个后台任务轮询当前应用的变更。响应、超时或失败后，任务向 OpenAPI 批量读取正在订阅的键并逐键对比。查询失败会保留上一次的监听值，已删除的键按
`null` 分发。Bean 销毁时停止任务并关闭 HTTP 客户端。
