# MUCP 架构说明

## 1. 分层视图

MUCP 是**接入控制面**，位于 Agent/MCP 与原生协议之间。它不承载业务数据，只负责“把连接建立起来并托管好”。

```text
┌──────────────────────────────────────────────┐
│ Agent / Model                                │
│  发起 mucp.connect.request，收到 sessionId    │
├──────────────────────────────────────────────┤
│ MCP Layer（能力语义层）                       │
│  tools/list, resources/list, tools/call      │
│  ↑ capabilitiesEndpoint 来自 MUCP             │
├──────────────────────────────────────────────┤
│ MUCP Runtime（接入控制层）                    │
│  ProbeEngine       协议识别 / SystemDescriptor│
│  Resolver          Connector Registry 查询    │
│  Downloader        哈希 + 签名校验             │
│  AuthBroker        凭证注入 / 认证流程吸收      │
│  SessionManager    Session 生命周期 / 过期     │
│  HandoffBridge     能力入口移交 MCP Adapter    │
├──────────────────────────────────────────────┤
│ Connectors（驱动层）                          │
│  mysql / ssh / web / mail / ftp / smb / rdp   │
├──────────────────────────────────────────────┤
│ Target Systems（原生协议层）                   │
│  MySQL wire / SSH / HTTP / SMTP / IMAP ...    │
└──────────────────────────────────────────────┘
```

## 2. 运行时组件职责

| 组件 | 输入 | 输出 | 说明 |
|---|---|---|---|
| ProbeEngine | endpoint, port, preferredConnector | SystemDescriptor | 端口指纹、Banner、握手探测、人工指定 |
| Resolver | SystemDescriptor | connector manifest | 向 Registry 查询匹配的连接器（清单只描述能力） |
| DriverRegistry | 目录中的 `mucpDrivers`（id + 绑定连接器 + class + 来源） | `MucpDriver` 实例 | 身份是 id（无版本）；来源 builtin/classpath/download，Spring Bean 由 starter 直接登记；download 加载前先校验 sha256 与签名 |
| AuthBroker | credentialRef, Connection | AuthResult | 凭证从保险库注入，绝不进入 Agent 上下文 |
| SessionManager | AuthResult | sessionId | 托管连接池、过期、回收 |
| HandoffBridge | sessionId | capabilitiesEndpoint / mcpServer | 生成 MCP Adapter 可读的能力入口 |

## 3. 状态机

```text
        ┌──────────┐
        │ REQUEST  │  mucp.connect.request
        └────┬─────┘
             ▼
        ┌──────────┐   识别失败 → MUCP_PROTOCOL_UNKNOWN
        │ PROBING  │
        └────┬─────┘
             ▼
        ┌──────────────┐  校验失败 → MUCP_CONNECTOR_INTEGRITY_FAILED
        │ RESOLVING    │
        └────┬─────────┘
             ▼
        ┌──────────┐   需要认证 → MUCP_AUTH_REQUIRED
        │ CONNECT  │   认证失败 → MUCP_AUTH_FAILED
        └────┬─────┘
             ▼
        ┌──────────┐
        │ SESSION  │  会话过期 → MUCP_SESSION_EXPIRED
        └────┬─────┘
             ▼
        ┌──────────┐  移交失败 → MUCP_CAPABILITY_HANDOFF_FAILED
        │ HANDOFF  │
        └────┬─────┘
             ▼
        ┌──────────┐
        │ READY    │ → MCP Layer 暴露能力
        └──────────┘
```

## 4. 控制面与数据面分离

- **控制面消息**（MUCP）：短生命周期、低频，用于探测/解析/认证/移交。
- **数据面流量**（原生协议）：长生命周期、高频，由连接器直接与目标系统交互。

MUCP Runtime **MUST NOT** 代理数据面流量；否则将退化为网关，违背“不替代原生协议”的定位。

## 5. 传输绑定

MUCP 不强制绑定传输。推荐：

| 场景 | 推荐绑定 |
|---|---|
| 同进程 Agent | 本地 IPC / 函数调用 |
| 跨进程服务 | gRPC |
| 跨网络接入 | HTTPS + JSON |

消息语义与传输解耦，同一 `mucp.*` 消息可在不同绑定上表达。

## 6. 与策略层的关系

MUCP 只回答“能不能连上、连上后会话在哪”，不回答“该不该连”。权限、审批、审计由策略层负责：

```text
Agent ──请求──▶ Policy Layer ──允许──▶ MUCP Runtime ──▶ Connector ──▶ Target
                    │
                    └──拒绝/审批──▶ 不进入 MUCP
```

高危操作（删库、执行远程命令、群发邮件）**SHOULD** 由策略层要求审批，MUCP 只提供会话与能力入口。
