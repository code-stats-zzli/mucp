# Changelog

本项目遵循 [Semantic Versioning](https://semver.org/lang/zh-CN/)。

## [2.0.0] - 2026-12-16

### 新增
- v2 内核包 `com.omni.framework.mucp.v2`：`Principal` / `SecurityContext` / `AuthFlow` 五阶段状态机 /
  `AuthAttempt` 挂起态 / `V2Engine` 认证引擎；
- v1 → v2 兼容适配 `SingleStepAuthFlow`：v1 策略零改动接入 v2 内核；
- CAS 自动化登录 `CasAuthFlow`：纯 HTTP 六步握手，四个可插拔扩展点
  （`FormParser` / `TicketValidator` / `CookieJar` / `BrowserAdapter`）+ 可注入 `CasHttp`；
- CAS 演示页 `/mucp/v2/cas/*`：内存假 CAS Server，动态字段每次不同，逐步 trace；
- 11 个 v2/CAS 标准错误码（不改 v1 现有码）；
- `docs/v2/architecture-flow.md` 完整架构与流程图，`docs/v2/design-v2.md` §5A CAS 专项设计。

### 兼容
- v1 内核（七阶段 + 驱动四步 + 连接器七步）完全不变，1.x 测试全绿；
- 所有模块 maven 版本由 `0.1.0` 升为 `2.0.0`。

## [0.1.0] - 2026-12-03

### 新增

- 内置四类连接器：`web-connector`、`database-connector`、`ssh-connector`、`mail-connector`；
- 内置四个 MUCP 驱动：`web-driver`、`database-driver`、`ssh-driver`、`mail-driver`；
- 驱动多来源加载：`builtin`、`classpath`、`database`、Spring `@Bean`；
- 指纹识别：端口规则、服务横幅/响应头规则、未建模服务提示；
- 内置授权策略：`form-cookie`、`token-header`、`basic`、`password`、`imap-password`；
- 端点配置支持逻辑 driver id 与 `className@version` 两种选择方式；
- 配置覆盖链：端点显式 > 指纹识别 > 上层配置 > 默认目录 > 连接器默认型号。

### 已知限制

- `0.y.z` 阶段公共 API 可能调整；
- Redis、MongoDB、Kafka 等服务未建模，见 `fingerprints.unsupported`；
- 示例环境默认 `runtime.mock: true`，不真正连接外部系统。

### 迁移说明

首个版本，无迁移事项。