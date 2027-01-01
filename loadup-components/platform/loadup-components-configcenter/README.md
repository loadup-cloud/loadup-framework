# loadup-components-configcenter

业务代码使用 `ConfigCenterTemplate` 查询、发布和订阅配置，或用 `@DynamicConfig` 将 Spring bean 字段和回调绑定到配置键。应用通过 binder 依赖和 `loadup.configcenter.binder-type` 选择 XXL-Conf、Nacos 或 Apollo。

## 快速开始

添加对应 binder。业务库可单独依赖 `loadup-components-configcenter-api`。

```xml
<dependency>
    <groupId>io.github.loadup-cloud</groupId>
    <artifactId>loadup-components-configcenter-binder-xxl-conf</artifactId>
</dependency>
```

```yaml
loadup:
  configcenter:
    binder-type: xxl-conf
    binder:
      xxl-conf:
        address: http://localhost:8080/xxl-conf
        access-token: ${XXL_CONF_ACCESS_TOKEN}
        app-name: payments
        env: test
```

```java
import io.github.loadup.components.configcenter.DynamicConfig;
import org.springframework.stereotype.Component;

@Component
public class FeatureFlags {
    @DynamicConfig(value = "feature.payment.enabled", defaultValue = "false")
    private volatile boolean paymentEnabled;

    @DynamicConfig("feature.payment.mode")
    void paymentModeChanged(String mode) {
        // Apply the initial mode and subsequent changes. A missing value is null.
    }

    public boolean isPaymentEnabled() {
        return paymentEnabled;
    }
}
```

注解在单例 Spring bean 初始化后注册，应用启动时读取初值，后续变更异步生效。字段须为非静态、非 final 的 `volatile` 字段，使用 Spring 类型转换。回调签名为 `void method(String value)`。键和默认值支持 Spring 属性占位符。缺失或删除时使用默认值，省略默认值时传入 `null`。基本类型字段需要可转换的初值或默认值。Spring 销毁 bean 时解除注解订阅。

## Template 能力矩阵

| 能力 | XXL-Conf 2.2.1 | Nacos | Apollo |
|---|---|---|---|
| `getConfig(key[, default])`、`listKeys(prefix)` | OpenAPI，按环境和应用查询 | SDK 配置文档快照 | SDK 已发布配置 |
| `setConfig(key, value)`、`removeConfig(key)` | 返回 `false`，写入和删除通过 XXL-Conf 管理台 | SDK 按文档 CAS 发布 | 配置 Portal 凭证后编辑并发布 namespace |
| `addListener(key, consumer)`、`@DynamicConfig` | OpenAPI 长轮询与查值 | SDK 文档监听 | SDK namespace 监听 |

`setConfig` 或 `removeConfig` 返回 `true` 表示后端已接受操作。Nacos 和 Apollo 在 SDK 收到更新后刷新读取和监听。程序化监听只接收变更，配置删除时收到 `null`。`removeListener(key)` 仅移除当前 Template 登记的程序化监听。取消时逐个尝试，失败后抛出首个异常，再次移除同一键时仅重试失败的订阅。

## 迁移原 Local binder

将依赖换为 `loadup-components-configcenter-binder-xxl-conf`，设置 `binder-type: xxl-conf`，按应用和环境在 XXL-Conf 管理台录入配置键及初始值。原 Local binder 的进程内写入需要改由管理台完成，或使用支持程序化发布的 Nacos 或 Apollo。可用模块包括 [XXL-Conf](#loadup-components-configcenter-binder-xxl-conf)、[Nacos](#loadup-components-configcenter-binder-nacos) 和 [Apollo](#loadup-components-configcenter-binder-apollo)。

## 按工件接入

[api](#loadup-components-configcenter-api) · [binder-apollo](#loadup-components-configcenter-binder-apollo) · [binder-nacos](#loadup-components-configcenter-binder-nacos) · [binder-xxl-conf](#loadup-components-configcenter-binder-xxl-conf)

### loadup-components-configcenter-api

业务库依赖 `loadup-components-configcenter-api`，通过 `ConfigCenterTemplate` 操作配置或用 `@DynamicConfig` 绑定字段和回调。应用通过 binder 依赖和 `loadup.configcenter.binder-type` 选择 `xxl-conf`、`nacos` 或 `apollo`。

使用方式、回调约定和能力矩阵见 [ConfigCenter](README.md)。

### loadup-components-configcenter-binder-apollo

使用 `loadup-components-configcenter-binder-apollo` 和 `loadup.configcenter.binder-type: apollo`。在 `loadup.configcenter.binder.apollo` 配置 `meta`、`app-id`、`env`、`cluster` 和 `namespace`。默认环境、集群和 namespace 分别为 `DEV`、`default` 和 `application`。

| 能力 | 支持 |
|---|---|
| 查值、列出键 | Apollo SDK 已发布的 namespace |
| 注解或程序化监听 | Apollo SDK namespace 监听 |
| 写入和删除 | 可选。配置 `portal-url`、`portal-token` 和 `portal-operator` 后启用，token 需要目标 namespace 的编辑和发布权限 |

Portal 发布以 namespace 为单位，发布时会一并提交该 namespace 下的其他待发布变更。建议为程序化发布配置专用 namespace。编辑成功后发布仍可能失败，此时方法返回 `false`，编辑内容可能保留在 Portal 草稿中。

### loadup-components-configcenter-binder-nacos

使用 `loadup-components-configcenter-binder-nacos` 和 `loadup.configcenter.binder-type: nacos`。在 `loadup.configcenter.binder.nacos` 配置 `server-addr`、`namespace`、`data-id`、`group`、`file-extension`、毫秒级 `timeout` 和可选的 `username`、`password`。文档格式支持 `properties`、`yaml` 和 `yml`。

| 能力 | 支持 |
|---|---|
| 查值、列出键 | SDK 文档快照 |
| 注解或程序化监听 | SDK 文档监听，按键对比变更 |
| 写入和删除 | 读取最新完整文档后携带 MD5 原子比较并发布，冲突时返回 `false` |

变更通过 SDK 推送后进入本地快照。每次写入会重新渲染整个配置文档，适合将配置单独放在应用专用的 `data-id`。

### loadup-components-configcenter-binder-xxl-conf

使用 `loadup-components-configcenter-binder-xxl-conf` 和 `loadup.configcenter.binder-type: xxl-conf`。在
`loadup.configcenter.binder.xxl-conf` 配置 `address`（含部署的 context path）、`access-token`、`app-name` 和 `env`。

| 能力             | 支持                                                                      |
|------------------|---------------------------------------------------------------------------|
| 查值、列出键     | `queryData`、`queryKey`                                                   |
| 注解或程序化监听 | `monitor` 长轮询收到信号后批量重查订阅键                                  |
| 程序化写入和删除 | 返回 `false`。XXL-Conf 2.2.1 通过管理台写入和删除，修改仍会触发客户端监听 |

协议以 [XXL-Conf 2.2.1 的 OpenAPI 路由](https://github.com/xuxueli/xxl-conf/blob/2.2.1/xxl-conf-admin/src/main/java/com/xxl/conf/admin/business/openapi/OpenApiController.java)
为准。
