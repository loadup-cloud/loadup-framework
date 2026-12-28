# Authorization

基于 Spring Security 标准方法安全的薄封装。引入后启用 `@PreAuthorize` 和 `@Secured`；`UserContext` 从
`SecurityContextHolder` 读取当前用户。

MVC 可用 `UserContext.requireUserId(authentication, errorCode)` 获取非空白用户 ID，失败时抛出调用方指定的错误码。

```xml
<dependency>
  <groupId>io.github.loadup-cloud</groupId>
  <artifactId>loadup-components-authorization</artifactId>
</dependency>
```

```yaml
loadup:
  security:
    method-security:
      enabled: true
```

```java
@PreAuthorize("hasAuthority('order:create')")
public void createOrder(OrderCreateCommand command) {
    // ...
}
```

此组件不创建 HTTP `SecurityFilterChain`，也不验签。需要 JWT 认证时引入 `loadup-components-oauth-server-core`；自定义认证场景可由应用自行提供
`SecurityFilterChain`。

`LoadUpUser` 实现 JDK `Principal`，`getName()` 返回稳定的 `userId`。因此 `Authentication.getName()` 与审计记录中的
`actorId` 使用用户 ID，而不是用户名或用户对象的字符串表示；使用自定义认证时应设置 `userId`。

| 能力           | 说明                                       |
|----------------|--------------------------------------------|
| 方法级授权     | Spring Security 注解与 SpEL                |
| 当前用户上下文 | `UserContext` 适配 `SecurityContextHolder` |
| 请求认证       | 由 Resource Server 或应用安全链提供        |
