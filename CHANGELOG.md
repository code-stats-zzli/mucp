# Changelog

本项目遵循 [Semantic Versioning](https://semver.org/lang/zh-CN/)。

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