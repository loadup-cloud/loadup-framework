# LoadUp Components Captcha 架构

## 职责与边界

验证码的聚合模块，负责组织下列子模块。

## 子模块关系

此 POM 聚合以下模块，具体实现和配置由各子模块负责：

- [`loadup-components-captcha-api`](#loadup-components-captcha-api-实现)
- [`loadup-components-captcha-binder-tianai`](#loadup-components-captcha-binder-tianai-实现)
- [`loadup-components-captcha-binder-nanocaptcha`](#loadup-components-captcha-binder-nanocaptcha-实现)

## 分层与调用路径

`CaptchaTemplate` 统一生成与校验入口，单个 `CaptchaProvider` 负责算法及存储细节。

```text
loadup-components-captcha
  └─ loadup-components-captcha-api
  └─ loadup-components-captcha-binder-nanocaptcha
  └─ loadup-components-captcha-binder-tianai
```

聚合 POM 组织模块与版本，运行时依赖由子模块决定。

## 设计取舍

聚合层只表达模块组合和依赖方向，实际能力由选定的子模块提供。

集成方式与配置示例见 [README.md](README.md)。

## 工件边界与实现

### loadup-components-captcha-api 实现

- [ `CaptchaAutoConfiguration`](loadup-components-captcha-api/src/main/java/io/github/loadup/components/captcha/autoconfigure/CaptchaAutoConfiguration.java)
- [`CaptchaProvider`](loadup-components-captcha-api/src/main/java/io/github/loadup/components/captcha/CaptchaProvider.java)
- [`CaptchaTemplate`](loadup-components-captcha-api/src/main/java/io/github/loadup/components/captcha/CaptchaTemplate.java)
- [`DefaultCaptchaTemplate`](loadup-components-captcha-api/src/main/java/io/github/loadup/components/captcha/DefaultCaptchaTemplate.java)

`CaptchaTemplate` 统一生成与校验入口，单个 `CaptchaProvider` 负责算法及存储细节。

```text
业务调用 → CaptchaTemplate → SPI/领域契约 → 运行时实现
```

接口模块固定业务侧依赖方向；实现与基础设施通过独立模块接入。

#### 装配规则

- `CaptchaAutoConfiguration` 在以下条件下生效
    - `@ConditionalOnSingleCandidate(CaptchaProvider.class)`
    - `@ConditionalOnMissingBean(CaptchaTemplate.class)`

#### 扩展契约

- [`CaptchaProvider`](loadup-components-captcha-api/src/main/java/io/github/loadup/components/captcha/CaptchaProvider.java)：由实现方或调用方按接口定义对接。
- [`CaptchaTemplate`](loadup-components-captcha-api/src/main/java/io/github/loadup/components/captcha/CaptchaTemplate.java)：由实现方或调用方按接口定义对接。

#### 配置归属

- [`CaptchaProperties`](loadup-components-captcha-api/src/main/java/io/github/loadup/components/captcha/CaptchaProperties.java) 绑定 `loadup.captcha`。

### loadup-components-captcha-binder-nanocaptcha 实现

- [ `NanocaptchaAutoConfiguration`](loadup-components-captcha-binder-nanocaptcha/src/main/java/io/github/loadup/components/captcha/nanocaptcha/autoconfigure/NanocaptchaAutoConfiguration.java)
- [`NanocaptchaProvider`](loadup-components-captcha-binder-nanocaptcha/src/main/java/io/github/loadup/components/captcha/nanocaptcha/NanocaptchaProvider.java)

`CaptchaTemplate` 统一生成与校验入口，单个 `CaptchaProvider` 负责算法及存储细节。

#### 装配规则

- `NanocaptchaAutoConfiguration` 在以下条件下生效
    - `@ConditionalOnClass(ImageCaptcha.class)`
    - `@ConditionalOnProperty(prefix = "loadup.captcha", name = "binder-type", havingValue = "nanocaptcha")`

#### 配置归属

- [`NanocaptchaProperties`](loadup-components-captcha-binder-nanocaptcha/src/main/java/io/github/loadup/components/captcha/nanocaptcha/NanocaptchaProperties.java) 绑定
  `loadup.captcha.binder.nanocaptcha`。

#### 校验与存储边界

空 ID、非字符串输入及不存在或过期的验证码返回 `false`。字符串比较忽略大小写及两端空白；第一次有效类型的校验尝试即消费答案，错误答案也不可重试。非字符串输入不消费答案。

答案保存在当前 JVM，达到 5000 条时清理过期条目；这不是硬容量上限，也不适合多实例共享校验。接入方需限制生成频率，并保证生成和校验落到同一实例。测试通过
SDK 构造边界提供固定答案，真实 PNG 渲染覆盖数字和拉丁字符集，不反射读取答案。

#### NanoCaptcha 3.0 兼容性

使用 `ImageCaptcha.Factory.Builder.build().create()` 生成验证码，背景生产器位于 `image.background` 包。3.0 已移除中文生成器，
`content` 仅支持 `numbers` 和 `latin`；中文或其他未知字符集在生成时抛出 `IllegalArgumentException`，不再静默回退为数字。校验继续由
binder 比较答案，保留忽略大小写、两端空白及单次消费语义。

### loadup-components-captcha-binder-tianai 实现

- [ `TianaiCaptchaAutoConfiguration`](loadup-components-captcha-binder-tianai/src/main/java/io/github/loadup/components/captcha/tianai/autoconfigure/TianaiCaptchaAutoConfiguration.java)
- [`TianaiCaptchaProvider`](loadup-components-captcha-binder-tianai/src/main/java/io/github/loadup/components/captcha/tianai/TianaiCaptchaProvider.java)

`CaptchaTemplate` 统一生成与校验入口，单个 `CaptchaProvider` 负责算法及存储细节。

#### 装配规则

- `TianaiCaptchaAutoConfiguration` 在以下条件下生效
    - `@ConditionalOnClass(TACBuilder.class)`
    - `@ConditionalOnProperty(prefix = "loadup.captcha", name = "binder-type", havingValue = "tianai", matchIfMissing = true)`

#### 配置归属

- [`TianaiCaptchaProperties`](loadup-components-captcha-binder-tianai/src/main/java/io/github/loadup/components/captcha/tianai/TianaiCaptchaProperties.java) 绑定
  `loadup.captcha.binder.tianai`。

#### 校验失败与日志

支持数值百分比、轨迹对象及轨迹 JSON；空 ID、空输入、非法 JSON、未知输入类型或引擎异常返回 `false`。解析异常只记录异常类型，不记录轨迹
JSON、异常消息或异常链，避免解析器泄露请求内容。关闭默认资源时由接入方提供资源，过期配置按类型传入引擎。
