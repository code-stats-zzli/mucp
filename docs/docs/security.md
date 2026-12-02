# MUCP 安全与治理边界

## 1. 凭证安全

- 凭证 **MUST NOT** 出现在 Agent 上下文、MUCP 明文消息、日志或错误详情中。
- MUCP 消息中 **MUST** 使用 `credentialRef`，例如 `vault://prod/mysql_ro`。
- 凭证解析与注入由 Runtime / 凭证保险库完成；连接器只接收注入后的运行时凭证。
- CodeStats 实证：Web/通用连接器密码经 SM4 加密落盘；SSH 密码只进内存缓存；所有连接器查询接口只返回 `hasPassword` 布尔标记，不回显明文。这一模式 **SHOULD** 成为 MUCP 实现的基线。

## 2. 驱动供应链安全

- 下载包、哈希与签名是 **驱动配置** 的一部分（不在连接器 manifest 内）；`download` 来源驱动在加载时 **MUST** 校验 `sha256`（包字节）与 `signature`（描述签名）。
- 校验失败 **MUST** 拒绝加载并返回 `MUCP_CONNECTOR_INTEGRITY_FAILED`。
- Runtime **SHOULD** 维护来源白名单与版本锁定，防止恶意驱动投毒。
- 连接器 manifest 中的 `permissions` **SHOULD** 被 Runtime 检查，超出声明的能力 **MUST NOT** 被授予。

## 3. 会话安全

- `sessionId` **SHOULD** 使用不可预测标识（如 ULID / UUIDv7），**MUST NOT** 包含可推断的端点或凭证信息。
- 会话 **MUST** 有明确过期策略；过期后 **MUST** 返回 `MUCP_SESSION_EXPIRED` 并触发资源回收。
- `capabilitiesEndpoint` **MUST** 绑定到已认证会话，防止越权读取能力描述。

## 4. 与策略层的边界

MUCP 不定义权限策略。以下职责属于策略层，MUCP **MUST NOT** 自行实现：

- 用户/角色的访问权限判定
- 高风险操作的审批流
- 审计日志的合规留存
- 企业 IAM 集成

高危操作（删库、远程命令执行、群发邮件等）**SHOULD** 由策略层要求审批后才进入 MUCP 流程。

## 5. 能力语义边界

MUCP 只移交能力**入口**，不定义能力**语义**：

- MUCP 输出 `capabilitiesEndpoint` / `mcpServer`。
- MCP Adapter 读取后生成 tools/resources 描述。
- 参数校验、调用边界、返回结构属于 MCP 语义层。

这一分离保证 MUCP 不必随业务能力变化而频繁改版。

## 6. 威胁模型速览

| 威胁 | 缓解 |
|---|---|
| 凭证泄露给 Agent | 凭证引用 + 保险库注入，明文不入上下文 |
| 恶意连接器 | 哈希 + 签名 + 来源白名单 + 权限声明 |
| 会话劫持 | 不可预测 sessionId + 过期 + 绑定 capabilitiesEndpoint |
| 端点探测被用于内网扫描 | 策略层审批 + Runtime 限制可探测范围 |
| 认证流程被钓鱼 | 连接器只对接 Registry 认证源，MUCP 不接收明文凭证 |

## 7. 非目标声明

MUCP 不承担企业 IAM 与审计治理，不保证所有黑盒系统都能自动识别。无法识别时 **MUST** 支持人工指定连接器，并保持与自动识别同一套会话/移交流程。
