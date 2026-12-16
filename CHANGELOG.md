# Changelog

本项目遵循 [Semantic Versioning](https://semver.org/lang/zh-CN/)。

## [2.0.0] - 2026-12-16

### 架构级改造
认证状态机成为**唯一主架构**，不做旁挂包、不保留 v1 兼容层：

- 认证内核直接落在主认证包 `com.omni.framework.mucp.auth`：`Principal` / `SecurityContext` /
  `AuthFlow` 五阶段状态机 / `AuthAttempt` 挂起态 / `AuthEngine` 认证引擎；
- 驱动建连经 `AuthEngine.authenticate()` 产出 `SecurityContext`，连接持有它，连接器续期也走它——
  主链路全程只认认证流；
- `AuthEngine` 吸收策略注册与解析链（mock → URL auth → 域默认 → 无认证），
  删除 `AuthStrategyRegistry` / `DefaultAuthStrategyRegistry` / `AuthContext`；
- `StrategyAuthFlow` 把 `AuthStrategy` 扶正为单步认证流，form/basic/token/apikey 继续复用。

### 新增
- CAS 自动化登录 `auth.cas.CasAuthFlow`：纯 HTTP 六步握手，四个可插拔扩展点
  （`FormParser` / `TicketValidator` / `CookieJar` / `BrowserAdapter`）+ 可注入 `CasHttp`；
- CAS 演示页 `/mucp/cas/*`：内存假 CAS Server，动态字段每次不同，逐步 trace；
- 认证状态机标准错误码（挑战 / attempt 过期 / 重放 / 超限 / CAS 校验失败等）；
- `docs/docs/architecture-flow.md` 完整架构与流程图，`docs/docs/design-auth.md` 认证设计；
- 文档统一到 `docs/docs/`，消除版本代际目录与编号倒挂。

### 变更
- `MucpConnection.auth()` 返回类型由 `AuthContext` 改为 `SecurityContext`；
- `MucpDriver.bind` 注入 `AuthEngine` 替代策略注册表；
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