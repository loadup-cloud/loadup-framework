# Loadup Common DTO

提供通用响应、分页、金额值、事件信封和通用校验，不依赖 ORM、MapStruct 或 Spring 运行库。

可选时间过滤条件使用 `BusinessTime.normalize(value)`，空值保持为空。

## 引入

```xml
<dependency>
    <groupId>io.github.loadup-cloud</groupId>
    <artifactId>loadup-commons-dto</artifactId>
</dependency>
```

## 设计

内部边界、依赖与源码入口见 [ARCHITECTURE.md](ARCHITECTURE.md)。

## 接入步骤

## 对外契约

- [`DTO`](src/main/java/io/github/loadup/commons/dto/DTO.java)
- [`ResultCode`](../loadup-commons-error/src/main/java/io/github/loadup/commons/result/ResultCode.java)
- [`IEnum`](src/main/java/io/github/loadup/commons/enums/IEnum.java)
- [`CommonConstants`](src/main/java/io/github/loadup/commons/constant/CommonConstants.java)
- [`AssertionCallback`](src/main/java/io/github/loadup/commons/error/AssertionCallback.java)

## 金额与币种

`io.github.loadup.commons.money.Money` 是不可变金额对象，字段为 `long cent`、`Currency currency`、`String currencyValue`
。cent 表示该币种的最小十进制单位，currencyValue 由 Currency 自动生成 ISO 字母代码，不能独立修改。

```java
Money amount = Money.ofMinor(1234, CurrencyEnum.CNY);
// getCent() == 1234; getCurrencyValue() == "CNY"; toMajor() == 12.34
```

`Money` 在 DTO 模块，计算及格式化在 util 模块，保持 dto 不依赖 util。

| 能力         | 契约                                                                                     |
|--------------|------------------------------------------------------------------------------------------|
| Money        | 不可变、有符号 long，按币种精度转换 BigDecimal，仅同币种可比较                           |
| CurrencyEnum | JDK 25.0.4.1 ISO 4217 目录快照，共233项，包含历史及特殊代码                              |
| 币种代码     | getCode 字母代码；getNumericCode 三位字符串，保留前导零                                  |
| 显示符号     | 保留指定 CNY/USD/HKD/TWD/EUR/GBP/JPY/BRL 符号；其他采用 JDK Locale.US 符号，缺失时为代码 |
| JSON         | `{"cent":1234,"currencyValue":"CNY"}`，两个必填字段，Currency 与精度不重复输出           |

JPY
使用0位，CNY/USD使用2位，KWD使用3位，CLF使用4位，不统一除以100。[JDK Currency 精度定义](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/Currency.html#getDefaultFractionDigits())。

特殊代码如 XAU/XXX 在枚举中保留，但没有定义最小单位，Money 拒绝使用。枚举收录不表示渠道支持或当前可交易；业务应用自行限定可用币种。升级
JDK 后应核对目录变化，历史/特殊代码数字编码可能重复，因此不提供默认按数字代码反查。

JSON cent 为整数；超出 JavaScript 安全整数范围时，前端应采用字符串 DTO/大整数处理，不能依赖普通 number 保留精度。Jackson 3
往返测试源码位于 util 模块，尚未运行。

## 查询、命令与分页

纯 ID 查询复用 `io.github.loadup.commons.request.query.IdQuery`；业务写操作采用 `<业务对象><动作>Command`，查询采用
`<业务对象><条件>Query`，分页采用 `<业务对象>PageQuery`。分页结果无需为各模块单独定义 DTO。

```java
// Facade / application result
PageDTO<FileResourceDTO> page = facade.list(actor, false, null, 1, 20);
// Controller response: result + data array + pageInfo
PageResponse<FileResourceDTO> response = PageResponse.of(page);
```

`PageDTO.map(converter::toView)` 支持展示 DTO 转换并保留分页元数据。PageResponse 实现 IResponse，WebMVC
不重复包裹，仍支持统一展示脱敏。Web 非分页成功响应使用 SuccessResponse，错误响应使用 FailureResponse。

## 错误契约

ResultCode 与 CommonException 由 [commons-error](../loadup-commons-error/README.md) 提供。Result 是不可变响应元数据，失败工厂只接收枚举
ResultCode。FailureResponse.of (code) 或 of (code, traceId) 不接收字符串错误码/文案；读取外部报文仍支持 Jackson creator。

## 分页契约

纯分页输入使用 `io.github.loadup.commons.dto.PageQuery`。HTTP 字段为 `page` 与 `size`，缺失或为 null 时分别取 1 与
20。显式非法值会被拒绝，每页上限为 100。业务查询保留自身筛选字段及平面分页字段，通过 `PageQuery.normalized`
复用规则并保留所属模块错误码。可变的 UPMS 查询在服务边界通过 `pagination()` 校验。各业务维护自己的排序白名单。

领域 Gateway 返回 `io.github.loadup.commons.domain.PageResult<T>`。应用层通过 Spring 注入的 MapStruct converter 和
`PageResult.map` 转换元素，使用 `PageDTO.of(result)` 保留数量、页码和每页长度。Facade 返回 `PageDTO`，Web Controller 返回
`PageResponse`。

Web 分页 JSON 形如 `{result, data: [...], pageInfo: {totalCount, pageIndex, pageSize, ...}}`，`data` 为当前页数组。
`SuccessResponse` 用于 Web 普通成功响应。空 `PageDTO` 使用空数组与 0/1/20 作为元数据默认值。原有业务分页包装、
`DictionaryTypePageQuery`、`AccountLoginPageQuery` 或 `SuccessResponse.ofPage` 的 Java 调用方需切换到共享契约。HTTP URL
和载荷字段保持原有契约。

## 内部服务响应

`ServiceResult<T>(Result result, T data)` 是内部服务 HTTP 信封，不属于 sealed `IResponse`，也不用于 Web 响应或业务 Java
接口。业务 Facade、本地模块和控制器委托层返回 DTO 或 JDK 值，业务失败抛 `CommonException`；Controller 只负责把结果包成
`ServiceResult.success(data)`（要求 data 非空，不提供无参成功工厂）或由内部异常处理器转换失败。

内部成功响应为 HTTP 200，`result` 为成功且 `data` 非空；业务拒绝为 HTTP 200，`result` 为失败态且 `data` 为 null；系统故障
保留 HTTP 5xx，认证与权限失败保留 HTTP 401/403。内部信封不带 `traceId`，不携带远端文案。内部 HTTP 分页使用
`ServiceResult<PageDTO<T>>`，JSON 为 `{result, data: {data: [...], pageInfo: {...}}}`，与 Web 平面
`PageResponse` 区分。`ServiceInvoker` 解包成功数据、白名单映射失败码并拒绝格式异常；相关规则由 HTTP 组件实现。

## 职责迁移

持久化基类使用 `io.github.loadup.components.database.dataobject.BaseDO`，来自 `loadup-components-database`。
共享映射配置使用 `io.github.loadup.components.runtime.mapping.LoadUpMapStructConfig`，来自 `loadup-components-runtime`。
渠道基础词汇和 `ChannelAmounts.cnyAmount` 来自 `loadup-pay-payment-channel-contracts`；商业合约引用来自 Pay
的 `pay-contracts-commercial`。消费方按实际源码直接声明依赖，不通过 DTO 隐式引入这些能力。
