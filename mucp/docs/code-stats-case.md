# CodeStats 实证：MUCP 的現有落地映射

MUCP 不是空中楼阁。CodeStats 项目已经实现了 MUCP 核心链条的大部分环节，本文件把它们映射到规范术语，作为 Draft 1.0 的现实依据。

## 1. 资产发现 → Probe / Descriptor

| MUCP 概念 | CodeStats 实现 |
|---|---|
| ProbeEngine | `PortScanner`（TCP 连通）、`BannerProbe`（HTTP/TLS/服务指纹）、`LocalScanService`（本机监听表）、`PresetCatalog`（预置目标目录） |
| SystemDescriptor | `PortFinding`：host/port/protocol/serviceType/product/version/banner/confidence/needsCredential/homeUrl/loginUrl |
| 人工指定 | 前端按服务类型分类的目录树 + 下拉多选 + 用户弹窗填凭据 |

关键文件：

```text
discover/service/PortScanner.java
discover/service/BannerProbe.java
discover/service/LocalScanService.java
discover/service/PresetCatalog.java
discover/model/PortFinding.java
```

## 2. Connector Registry → 连接器工厂

`ConnectorFactory` 按类型分发到既有存储，等价于 MUCP 的 Connector Registry：

| 类型 | 分发目标 |
|---|---|
| WEB | `WebConnectorService` |
| SSH | `SshConnectionService` + `JschSshClient` |
| DATABASE | `DataSourceConfigService` |
| MAIL/FTP/SMB/RDP/MQ/CUSTOM | `ServiceConnectorRecord` → `discover/connectors.json` |

`types()` 方法返回的类型目录，就是一份运行时 Connector Manifest 清单的雏形。

## 3. Auth Broker → 凭据注入与会话

- 用户通过弹窗提供用户名/密码；
- WEB 连接器登录后取得 token 并维持会话；
- 密码经 SM4 加密落盘或只存内存；
- 连接器查询接口只回传 `hasPassword`，不回显明文。

这对应 MUCP 的 `credentialRef` + AuthBroker + SessionManager 三件套，差别在于 CodeStats 目前是用户直接输入而非保险库引用——这正是规范中 CredentialRef 要标准化的方向。

## 4. 能力移交 → 页面分析 / 网站分析

- `WebAnalysisService` 读取连接器首页地址，自动回填并开始爬取；
- `PageAnalysisService` 通过 Playwright 无头浏览器模拟交互，列出 API、参数、响应样本；
- 发现的能力（API 列表）就是交给 Agent/MCP 的 `CapabilityHint` 的具体形态。

## 5. 差距与演进方向

| MUCP 要求 | CodeStats 现状 | 演进 |
|---|---|---|
| 连接器自动下载 + 签名校验 | 连接器内置于项目，无 Registry 分发 | 抽出 Connector Registry 服务，增加 manifest + 签名 |
| `credentialRef` 保险库 | 用户弹窗输入 + SM4 落盘 | 引入凭证 URI，接入保险库 |
| 标准错误码 | 各模块自定义错误文案 | 统一映射到 MUCP 错误模型 |
| MCP Adapter 移交 | API 列表仅前端展示 | 生成 MCP tools/resources 描述 |
| 策略层审批 | 无 | 增加策略网关，覆盖高危操作 |

## 6. 结论

CodeStats 已经用工程实践验证了 MUCP 的核心假设：**接入可以协议化**。缺失的部分（Registry 分发、凭证引用、能力移交 MCP）是标准化问题，而非技术可行性问题。这正是提出 MUCP 规范的价值——把已经跑通的工程经验上升为可复用的协议。
