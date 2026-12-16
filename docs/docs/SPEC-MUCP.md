# MUCP 规范说明

**名称**：Model Unified Connection Protocol
**缩写**：MUCP
**版本**：Draft 1.0
**状态**：Draft / 征求意见稿
**适用范围**：AI Agent、模型运行时、连接器运行时、企业异构系统接入
**关键词**：MUST、MUST NOT、SHOULD、SHOULD NOT、MAY 按 RFC 2119 解释

---

## 1. 摘要

MUCP 是面向 AI 模型与 Agent 的统一接入控制协议。它运行在应用层协议之上，不替代目标系统原生协议，而是完成以下职责：

1. 与目标系统进行系统信息交流：识别系统类型、可用协议、连接器需求与能力线索。
2. 根据端点信息自动解析并下载连接器。
3. 由连接器建立连接并吸收底层认证流程。
4. 托管已认证会话，并将能力描述移交 MCP 层。

一句话边界：

> **MUCP 管“连得上、认证过、会话在、能力可移交”；MCP 管“能干什么、怎么调”；策略层管“允不允许、审不审计”。**

## 2. 动机

MCP 解决了 AI 如何发现和调用工具/资源，但没有标准化“AI 如何连上异构系统、如何完成认证、如何保持会话”。在 Agent 需要访问数据库、SSH、Web、邮箱等系统时，每个系统都要重复探测、登录、试错，形成“接入税”。

MUCP 将这层接入能力协议化，使接入从一次性人工动作变为可复用基础设施。

## 3. 协议定位

### 3.1 MUCP 是应用层协议之上的协议

MUCP 不定义新的数据库线协议、SSH 协议或 HTTP 语义。它位于应用层协议之上，负责**接入控制面**：

- **控制面**：MUCP 消息，用于探测、系统信息交流、连接器解析、下载、会话建立与能力移交。传输可绑定 HTTPS、gRPC 或本地 IPC，本规范不强制绑定某一传输。
- **数据面**：由连接器使用目标系统原生协议（MySQL wire protocol、SSH、HTTP、SMTP/IMAP 等）建立。

因此，MUCP 是**接入控制协议**，不是替代 HTTP / SSH / MySQL 的传输协议。

### 3.2 与 MCP 的关系

| 层 | 协议 | 职责 |
|---|---|---|
| 能力语义层 | MCP | 描述工具、资源、参数、调用边界 |
| 接入控制层 | MUCP | 系统信息交流、协议识别、连接器下载、认证、会话托管 |
| 原生协议层 | HTTP / SSH / MySQL / SMTP 等 | 实际数据交换 |

MUCP 完成接入后，**MUST** 将已认证会话及能力发现入口移交 MCP Adapter；MCP 再向 Agent 暴露能力。

## 4. 术语

| 术语 | 定义 |
|---|---|
| Agent | 发起接入请求的 AI 模型或智能体 |
| MUCP Runtime | 实现 MUCP 的运行时，负责探测、连接器解析、下载、会话管理 |
| Connector Registry | 连接器注册与分发服务 |
| Connector | 协议适配驱动，实现 MUCP Connector Interface |
| Target System | 被接入的数据库、SSH 主机、Web 服务、邮件系统等 |
| Session | 已认证连接会话，由 MUCP Runtime 托管 |
| SystemDescriptor | 系统信息交流结果，描述系统类型、协议、连接器需求与能力线索 |
| CredentialRef | 凭证引用，指向凭证保险库中的条目，而非明文凭证 |

## 5. 架构

```text
+--------------------------------------+
| Agent / Model                        |
+--------------------------------------+
| MCP Layer（能力语义）                 |
+--------------------------------------+
| MUCP Runtime（接入控制面）            |
|  - Probe / Descriptor                |
|  - Connector Resolver & Downloader   |
|  - Auth Broker / Session Manager     |
+--------------------------------------+
| Connectors（MySQL/SSH/HTTP/SMTP...） |
+--------------------------------------+
| Target Systems（原生应用层协议）       |
```

## 6. 核心流程

### 6.1 接入请求

Agent 或用户向 MUCP Runtime 提供：

- `endpoint`：IP 或主机名
- `port`：端口
- `credentialRef`：凭证引用（**MUST NOT** 在 MUCP 消息中传明文密码）
- 可选 `preferredConnector`

### 6.2 系统信息交流与协议识别

MUCP Runtime **MUST** 执行至少一种识别：

- 端口指纹
- Banner / 握手探测
- 连接器提供的 probe 能力
- 用户显式指定

输出 `SystemDescriptor`，包含系统类型、协议、连接器标识、能力线索。识别置信度 **SHOULD** 一并给出；无法识别时 **MUST** 支持人工指定连接器。

### 6.3 连接器解析与自动下载

MUCP Runtime **MUST** 向 Connector Registry 查询连接器清单，并按需下载。下载包 **MUST** 包含：

- 连接器标识与版本
- 支持的协议与系统类型
- 入口实现与依赖
- 完整性哈希与签名
- 权限声明

Runtime **MUST** 校验哈希与签名，**SHOULD** 支持来源白名单与版本锁定。校验失败 **MUST** 返回 `MUCP_CONNECTOR_INTEGRITY_FAILED`，且 **MUST NOT** 加载该连接器。

### 6.4 连接与认证

Connector **MUST** 实现统一接口：

```text
probe(endpoint) -> SystemDescriptor
connect(config) -> Connection
authenticate(connection, credentialRef) -> AuthResult
describeCapabilities(connection) -> CapabilityHint
close(connection)
```

认证凭证由 Runtime 或凭证保险库注入，**MUST NOT** 暴露给 Agent 上下文。

### 6.5 会话托管与能力移交

认证成功后，MUCP Runtime **MUST** 创建 Session，返回：

- `sessionId`
- `systemDescriptor`
- `capabilitiesEndpoint`（供 MCP Adapter 读取能力描述）

MCP Adapter **SHOULD** 基于该会话生成 MCP 工具/资源描述，供 Agent 调用。移交失败 **MUST** 返回 `MUCP_CAPABILITY_HANDOFF_FAILED`。

## 7. 消息示例（非强制编码）

以下示例使用 JSON 表达消息语义，MUCP 不强制编码格式。

### 7.1 接入请求

```json
{
  "type": "mucp.connect.request",
  "endpoint": "10.0.0.12",
  "port": 3306,
  "credentialRef": "vault://prod/mysql_ro",
  "preferredConnector": "mysql"
}
```

### 7.2 系统信息交流结果

```json
{
  "type": "mucp.system.descriptor",
  "systemType": "mysql",
  "protocol": "mysql-wire",
  "connector": "mysql-connector",
  "connectorVersion": ">=1.0.0",
  "confidence": 95,
  "capabilityHint": ["query", "listTables", "describeTable"]
}
```

### 7.3 连接器解析

连接器清单只描述能力，不含驱动类名、版本、下载 URL、哈希与签名——这些属于 driver 配置，
由驱动在加载时自行管理（`builtin` / `classpath` / `download` / `spring-bean` 四种来源）。
驱动的身份是 `id`，**没有版本概念**；「目标系统版本 → 具体驱动类名」的映射写在连接器目录的
`versions[].range → class` 里（见 `docs/docs/design-model.md`）。

```json
{
  "type": "mucp.connector.resolve",
  "connector": "database-connector",
  "system": "mysql",
  "protocol": "mysql",
  "auth": "password",
  "confidence": 95
}
```

### 7.4 会话创建

```json
{
  "type": "mucp.session.created",
  "sessionId": "sess_01H...",
  "connector": "database-connector",
  "system": "mysql",
  "driver": "database-driver",
  "capabilitiesEndpoint": "mucp://session/sess_01H.../capabilities"
}
```

### 7.5 能力移交 MCP

```json
{
  "type": "mucp.capability.handoff",
  "sessionId": "sess_01H...",
  "mcpServer": "mcp://mysql/sess_01H..."
}
```

## 8. 错误模型

| 错误码 | 含义 |
|---|---|
| `MUCP_EP_NOT_REACHABLE` | 端点不可达 |
| `MUCP_PROTOCOL_UNKNOWN` | 无法识别协议 |
| `MUCP_CONNECTOR_NOT_FOUND` | 未找到连接器 |
| `MUCP_CONNECTOR_INTEGRITY_FAILED` | 连接器校验/签名失败 |
| `MUCP_AUTH_REQUIRED` | 需要认证 |
| `MUCP_AUTH_FAILED` | 认证失败 |
| `MUCP_SESSION_EXPIRED` | 会话过期 |
| `MUCP_CAPABILITY_HANDOFF_FAILED` | 能力移交 MCP 失败 |

错误响应 **SHOULD** 携带 `code`、`message`、`retryable`、`detail` 字段，**MUST NOT** 在 `message` 或 `detail` 中包含明文凭证。

## 9. 安全与治理边界

- 凭证 **MUST NOT** 出现在 Agent 上下文或 MUCP 明文消息中，**MUST** 使用凭证引用。
- 连接器下载 **MUST** 校验完整性与签名，**SHOULD** 限制来源。
- MUCP 不定义权限策略；权限、审批、审计由策略层负责。
- MUCP 不定义能力语义；能力语义由 MCP 描述。
- 高危操作 **SHOULD** 由策略层要求审批。

## 10. 非目标

MUCP 不替代 MCP；不替代 HTTP / SSH / MySQL 等原生协议；不定义业务能力语义；不承担企业 IAM 与审计治理；不保证所有黑盒系统都能自动识别，无法识别时应支持人工指定连接器。

## 11. 与 JDBC 的类比

JDBC 统一数据库驱动模型：Driver 接口、DriverManager、连接池。MUCP 将同一逻辑泛化到应用系统接入：Connector 接口、Connector Registry、Session Manager。区别是 JDBC 只覆盖数据库，MUCP 覆盖数据库、SSH、Web、邮件等异构系统。

## 12. 规范演进

| 版本 | 状态 | 变更 |
|---|---|---|
| Draft 1.0 | 征求意见稿 | 首次发布；定义三层分工、核心流程、消息示例、错误模型 |

## 13. 结语

JDBC 让程序不再关心“怎么连数据库”，MUCP 要让 Agent 不再关心“怎么连系统”。

MUCP 是应用层协议之上的接入控制协议：先完成系统信息交流、协议识别、连接器自动下载与认证会话托管，再通过 MCP 暴露能力。两层合起来，Agent 才具备从“知道能干什么”到“真正连上并动手”的完整链路。
