# LoadUp Components Extension

按业务场景注册、选择并调用扩展实现。扩展点继承 `IExtensionPoint`，同一扩展点可以有多份实现。

| Maven 工件 | 使用方 |
|---|---|
| [loadup-components-extension-api](#loadup-components-extension-api) | 定义扩展点、实现扩展或注入 `ExtensionExecutor` 的业务模块 |
| [loadup-components-extension-core](#loadup-components-extension-core) | 使用 Java 显式注册扩展的宿主 |
| [loadup-components-extension-spring-boot](#loadup-components-extension-spring-boot) | 需要 Bean 自动发现和场景上下文的 Spring Boot 宿主 |

## Spring Boot 接入

宿主导入 Framework BOM，添加 `io.github.loadup-cloud:loadup-components-extension-spring-boot`。在业务代码中声明扩展点，实现加上 `@Extension` 并注册成 Spring Bean。

```java
public interface Greeting extends IExtensionPoint {
    String greet();
}

@Component
@Extension(bizCode = "retail", useCase = "checkout", scenario = "web")
public class WebGreeting implements Greeting {
    public String greet() {
        return "Hello";
    }
}
```

注入 `io.github.loadup.components.extension.api.ExtensionExecutor` 后，指定场景调用。

```java
executor.execute(Greeting.class, BizScenario.valueOf("retail", "checkout", "web"), Greeting::greet);
```

通过 Spring 代理调用带 `@io.github.loadup.components.extension.annotation.BizScenario` 的业务方法时，也可使用从当前调用取得场景的重载。

## 从旧工件迁移

`loadup-components-extension` 现在是 Maven 聚合 POM。Spring Boot 宿主将依赖改为 `loadup-components-extension-spring-boot`，业务代码从 `extension.api` 包导入 `ExtensionExecutor`、`BizScenario` 和 `ExtensionNotFoundException`。手动装配方式见 Core 子模块。

[架构与路由规则](ARCHITECTURE.md)

## 按工件接入

### loadup-components-extension-api

业务模块使用此工件定义扩展点和 Provider，或依赖 `ExtensionExecutor`。

依赖坐标为 `io.github.loadup-cloud:loadup-components-extension-api`，版本由 Framework BOM 管理。

### loadup-components-extension-core

Java 宿主创建 `ExtensionRegistry`，通过 `replace` 注册 `ExtensionRegistration`，然后将 `DefaultExtensionExecutor` 注入调用方。

依赖坐标为 `io.github.loadup-cloud:loadup-components-extension-core`，版本由 Framework BOM 管理。

### loadup-components-extension-spring-boot

Spring Boot 宿主引入本工件后，可注入 `ExtensionExecutor`。将带 `@Extension` 的实现或 `ExtensionProvider` 注册成 Bean。

依赖坐标为 `io.github.loadup-cloud:loadup-components-extension-spring-boot`，版本由 Framework BOM 管理。
