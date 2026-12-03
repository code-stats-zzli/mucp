# 发版规则

本项目遵循 [Semantic Versioning 2.0.0](https://semver.org/lang/zh-CN/)。

## 公共 API

以下内容视为公共契约，变更驱动版本号：

- `mucp.*` 配置键及覆盖优先级；
- `connectors` / `mucpDrivers` / `authStrategies` / `fingerprints` 的字段语义；
- 驱动 SPI：`@MucpDriverBinding` 的 `id / connector / class` 约束；
- 端点 `endpoints` 的 `driver`、`credential-ref`、`system-type` 语义；
- 对外 MCP 接口与错误码。

内部实现类、私有方法、日志文案不属于公共 API。

## 版本号规则

- 修订号 Z：只做向下兼容的 bug 修复；
- 次版本号 Y：向下兼容的新功能，或标记弃用；
- 主版本号 X：任何不兼容修改，包括删除、重命名、改签名、改默认行为；
- `0.y.z` 阶段允许不兼容变更，但必须在 CHANGELOG 标注；
- 不确定是否兼容时，按不兼容处理，升主版本号。

## 预发布

- `-alpha`：内部验证；
- `-beta`：外部试用；
- `-rc`：候选发布，只修阻断问题；
- 正式版不得带预发布后缀。

## 发布流程

1. 确认公共 API 变更已分类：fix / feat / breaking；
2. 更新 `CHANGELOG.md`；
3. 修改构建文件版本号；
4. 跑完整测试与 API 兼容性检查；
5. 提交并打标签 `vX.Y.Z`；
6. 发布制品，已发布版本不可修改。

## 弃用

弃用公共 API 至少保留一个次版本，下一个主版本才能移除。

## 误发版

已发布版本不可修改；发现错误发新版本修正，并在 CHANGELOG 标注问题版本。