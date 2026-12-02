# MUCP Connector Interface 契约

连接器是 MUCP 的驱动层：它把某个目标系统的原生协议封装成统一接口，让 Runtime 无需理解每种协议的细节。

## 1. 必备接口

```text
probe(endpoint) -> SystemDescriptor
connect(config) -> Connection
authenticate(connection, credentialRef) -> AuthResult
describeCapabilities(connection) -> CapabilityHint
close(connection)
```

### 1.1 probe(endpoint)

- 输入：`endpoint`（host + port）与可选提示信息。
- 输出：`SystemDescriptor`，含 `systemType`、`protocol`、`confidence`、`connector` 需求。
- 要求：
  - **MUST** 是无副作用的只读探测，不得修改目标系统状态。
  - **SHOULD** 返回置信度；无法确定时 `systemType` 置 `unknown`，由 Runtime 回退到人工指定。
  - **SHOULD** 设置超时，避免阻塞 Runtime。

### 1.2 connect(config)

- 输入：连接配置（host、port、库名、业务根路径等），**不含明文密码**。
- 输出：`Connection` 句柄。
- 要求：**MUST** 使用原生协议建立连接；**MUST NOT** 自行保存凭证到日志或文件。

### 1.3 authenticate(connection, credentialRef)

- 输入：`Connection` 与 `credentialRef`。
- 输出：`AuthResult`（成功/失败、是否会话级 token、过期时间）。
- 要求：
  - 凭证由 Runtime 从保险库解析后注入，**MUST NOT** 由连接器向 Agent 回传凭证。
  - 认证失败 **MUST** 返回结构化错误码，便于 Runtime 映射 `MUCP_AUTH_REQUIRED` / `MUCP_AUTH_FAILED`。

### 1.4 describeCapabilities(connection)

- 输出：`CapabilityHint`，例如 `["query", "listTables", "describeTable"]`。
- 要求：只给**线索**，能力语义由 MCP Adapter 细化；**SHOULD** 标注能力是否高危。

### 1.5 close(connection)

- 要求：**MUST** 幂等；Runtime 在会话过期、任务结束、异常回收时调用。

## 2. Connector Manifest

连接器分发包 **MUST** 携带 `manifest.json`，字段见 `schemas/connector-manifest.schema.json`。核心字段：

| 字段 | 含义 |
|---|---|
| `id` / `version` | 连接器标识与版本 |
| `protocols` | 支持的原生协议 |
| `systemTypes` | 支持的目标系统类型 |
| `entry` | 入口实现类名 |
| `permissions` | 权限声明（网络、文件、命令等） |

> 驱动类名/版本/下载 URL/`sha256`/`signature` **不属于**连接器清单，它们是 driver 配置
> （`RuntimeConfig.DriverConfig`）的一部分，由驱动自己在加载时管理。四大类
> （web/database/ssh/mail）各自默认关联一个驱动，四大类下再按 `systemTypes` 分小类。

## 3. 类型映射（CodeStats 实证）

CodeStats 的 `ConnectorFactory` 已经实践了按类型分发的连接器注册模型：

| MUCP 类型 | CodeStats 现有实现 | 存储与凭证 |
|---|---|---|
| WEB | `WebConnectorService` | 密码 SM4 加密落盘；登录后取 token 维持会话 |
| SSH | `SshConnectionService` / `JschSshClient` | 密码仅内存缓存，不落盘 |
| DATABASE | `DataSourceConfigService` | 服务内部 SM4 加密 |
| MAIL / FTP / SMB / RDP / MQ / CUSTOM | `ServiceConnectorRecord` | SM4 加密后统一存 `discover/connectors.json` |

这说明 MUCP 的 Connector Registry 可以建立在既有连接器注册表之上，无需推翻现有系统。

## 4. 错误映射

连接器内部错误 **MUST** 映射到 MUCP 标准错误码：

| 连接器场景 | MUCP 错误码 |
|---|---|
| 目标不可达 / 超时 | `MUCP_EP_NOT_REACHABLE` |
| 协议不匹配 | `MUCP_PROTOCOL_UNKNOWN` |
| 未找到驱动 | `MUCP_CONNECTOR_NOT_FOUND` |
| 签名/哈希失败 | `MUCP_CONNECTOR_INTEGRITY_FAILED` |
| 需要凭证 | `MUCP_AUTH_REQUIRED` |
| 凭证错误 | `MUCP_AUTH_FAILED` |
| 会话失效 | `MUCP_SESSION_EXPIRED` |
| 能力移交异常 | `MUCP_CAPABILITY_HANDOFF_FAILED` |

## 5. 生命周期

```text
Registry 发布 → Runtime 下载校验 → 加载 → probe → connect → auth
      → describeCapabilities → 移交 MCP → close / 过期回收
```

连接器实例 **MAY** 被多个会话共享，但 **MUST** 保证连接与凭证的线程安全。
