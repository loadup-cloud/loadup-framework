# loadup-components-captcha

统一验证码组件： **facade = `CaptchaTemplate`（generate / verify）**，底层 OSS 可插拔，已
去 fork（不再内置 EasyCaptcha 代码）。业务侧只依赖 api，切换引擎只改 binder 依赖 + 配置。

## 模块结构

```
loadup-components-captcha/
├── loadup-components-captcha-api/                # CaptchaTemplate + CaptchaProvider SPI + 自动装配
├── loadup-components-captcha-binder-tianai/      # 行为验证码（滑块/旋转/点选），tianai-captcha 1.5.5
└── loadup-components-captcha-binder-nanocaptcha/ # 传统图像验证码（数字/字母），nanocaptcha 3.0
```

测试随对应 binder 一起维护。

## 快速开始

```xml
<dependency>
    <groupId>io.github.loadup-cloud</groupId>
    <artifactId>loadup-components-captcha-api</artifactId>
</dependency>

<!-- 任选一个 binder -->
<dependency>
    <groupId>io.github.loadup-cloud</groupId>
    <artifactId>loadup-components-captcha-binder-tianai</artifactId>
</dependency>
```

```yaml
loadup:
  captcha:
    binder-type: tianai        # tianai（默认）| nanocaptcha
    binder:
      tianai:
        init-default-resource: true   # 使用 jar 内置滑块/旋转模板
        default-type: SLIDER
        expire-seconds: { default: 120 }
      nanocaptcha:
        width: 130
        height: 48
        length: 4
        content: numbers       # numbers | latin
        expiration-seconds: 300
```

```java
@Service
public class LoginService {

    private final CaptchaTemplate captcha;

    public LoginService(CaptchaTemplate captcha) {
        this.captcha = captcha;
    }

    public CaptchaResponse newCaptcha() {
        return captcha.generate();               // 或 captcha.generate(CaptchaType.SLIDER)
    }

    public boolean check(String captchaId, Object input) {
        return captcha.verify(captchaId, input); // 滑块传百分比 Float；图像验证码传 String
    }
}
```

需要 HTTP 接口时，在集成方的 Controller 中调用 `LoginService.newCaptcha()`；验证码组件不绑定 HTTP 框架。

## 能力矩阵

| 能力                    | tianai                                   | nanocaptcha          |
|-------------------------|------------------------------------------|----------------------|
| 滑块 `SLIDER`           | ✓                                       | ✗                   |
| 旋转 `ROTATE`           | ✓                                       | ✗                   |
| 拼图 `CONCAT`           | ✓                                       | ✗                   |
| 点选 `WORD_IMAGE_CLICK` | ✓                                       | ✗                   |
| 字符图像 `WORD`         | ✗                                       | ✓                   |
| 校验单次有效            | ✓（引擎侧）                             | ✓（移除式）         |
| 过期                    | ✓（按类型配置）                         | ✓（内存 TTL）       |
| 存储                    | 引擎内置 LocalCacheStore（可扩展 Redis） | 进程内 Map（可扩展） |

> 行为验证码（tianai）是生产推荐：验证答案不返回前端、带轨迹校验。传统图像验证码
> （nanocaptcha）用于简单场景或无障碍替代。

## 许可证

Apache-2.0 — 详见项目根目录 [LICENSE](../../../LICENSE)。

## 按工件接入

### loadup-components-captcha-api

验证码的业务契约与接口模块；实现由独立模块提供。

#### 装配与配置

模块提供以下自动配置入口；实际启用条件和配置项以对应类及父模块 README 为准：

- `CaptchaAutoConfiguration`

#### 设计

内部边界、依赖与源码入口见 [ARCHITECTURE.md](ARCHITECTURE.md#loadup-components-captcha-api-实现)。

#### 接入步骤

通过 `loadup.captcha.binder-type` 选择 tianai 或 nanocaptcha；业务层注入 `CaptchaTemplate`。
运行时还需在应用侧引入一种对应 binder；仅有接口 jar 不会创建实际后端能力。

#### 配置入口

| 前缀             | 配置类                                                                                          |
|------------------|-------------------------------------------------------------------------------------------------|
| `loadup.captcha` | [`CaptchaProperties`](loadup-components-captcha-api/src/main/java/io/github/loadup/components/captcha/CaptchaProperties.java) |

#### 对外契约

- [`CaptchaProvider`](loadup-components-captcha-api/src/main/java/io/github/loadup/components/captcha/CaptchaProvider.java)
- [`CaptchaTemplate`](loadup-components-captcha-api/src/main/java/io/github/loadup/components/captcha/CaptchaTemplate.java)

#### 自动装配

- [ `CaptchaAutoConfiguration`](loadup-components-captcha-api/src/main/java/io/github/loadup/components/captcha/autoconfigure/CaptchaAutoConfiguration.java)
    - 启用条件：`@ConditionalOnSingleCandidate(CaptchaProvider.class)`。

### loadup-components-captcha-binder-nanocaptcha

验证码的具体后端适配模块；由集成方按需引入。

#### 装配与配置

模块提供以下自动配置入口；实际启用条件和配置项以对应类及父模块 README 为准：

- `NanocaptchaAutoConfiguration`

#### 设计

内部边界、依赖与源码入口见 [ARCHITECTURE.md](ARCHITECTURE.md#loadup-components-captcha-binder-nanocaptcha-实现)。

#### 接入步骤

通过 `loadup.captcha.binder-type` 选择 tianai 或 nanocaptcha；业务层注入 `CaptchaTemplate`。
此 jar 负责接入具体技术实现；业务模块继续面向 API/facade 编程。

#### 最小配置

```yaml
loadup:
  captcha:
    binder-type: nanocaptcha
```

同一应用只启用与该值对应的 binder；其他可选项见下方配置类及父模块 README。

#### 配置入口

| 前缀                                | 配置类                                                                                                              |
|-------------------------------------|---------------------------------------------------------------------------------------------------------------------|
| `loadup.captcha.binder.nanocaptcha` | [`NanocaptchaProperties`](loadup-components-captcha-binder-nanocaptcha/src/main/java/io/github/loadup/components/captcha/nanocaptcha/NanocaptchaProperties.java) |

#### 自动装配

- [ `NanocaptchaAutoConfiguration`](loadup-components-captcha-binder-nanocaptcha/src/main/java/io/github/loadup/components/captcha/nanocaptcha/autoconfigure/NanocaptchaAutoConfiguration.java)
    - 启用条件：`@ConditionalOnProperty(prefix = "loadup.captcha", name = "binder-type", havingValue = "nanocaptcha")`。

### loadup-components-captcha-binder-tianai

验证码的具体后端适配模块；由集成方按需引入。

#### 装配与配置

模块提供以下自动配置入口；实际启用条件和配置项以对应类及父模块 README 为准：

- `TianaiCaptchaAutoConfiguration`

#### 设计

内部边界、依赖与源码入口见 [ARCHITECTURE.md](ARCHITECTURE.md#loadup-components-captcha-binder-tianai-实现)。

#### 接入步骤

通过 `loadup.captcha.binder-type` 选择 tianai 或 nanocaptcha；业务层注入 `CaptchaTemplate`。
此 jar 负责接入具体技术实现；业务模块继续面向 API/facade 编程。

#### 最小配置

```yaml
loadup:
  captcha:
    binder-type: tianai
```

同一应用只启用与该值对应的 binder；其他可选项见下方配置类及父模块 README。

#### 配置入口

| 前缀                           | 配置类                                                                                                             |
|--------------------------------|--------------------------------------------------------------------------------------------------------------------|
| `loadup.captcha.binder.tianai` | [`TianaiCaptchaProperties`](loadup-components-captcha-binder-tianai/src/main/java/io/github/loadup/components/captcha/tianai/TianaiCaptchaProperties.java) |

#### 自动装配

- [ `TianaiCaptchaAutoConfiguration`](loadup-components-captcha-binder-tianai/src/main/java/io/github/loadup/components/captcha/tianai/autoconfigure/TianaiCaptchaAutoConfiguration.java)
    - 启用条件：
      `@ConditionalOnProperty(prefix = "loadup.captcha", name = "binder-type", havingValue = "tianai", matchIfMissing = true)`。
