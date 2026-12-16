# MUCP 架构设计（完整版）

> 本文描述的是**当前代码**，不是目标愿景。最后同步：2026-12-16。
> 架构基线：2.0.0（七阶段 + SETTLE 定稿点 + 驱动四步模板 + 连接器七步模板 + 认证状态机主链路）。
> 与设计稿的关系：`docs/docs/design-evolution.md` 记录已落地的演进决策，
> `docs/docs/design-auth.md` 描述认证模型（AuthFlow / SecurityContext / CAS），本文记录**系统现在怎么工作**。
> 认证已是主架构：驱动建连、连接持有、连接器续期全部直接走 `AuthFlow`/`SecurityContext`，
> 不再有旁挂的 v2 包，也没有 v1 兼容层。

---

## 1. 定位与边界

### 1.1 MUCP 是什么

MUCP 是**接入控制面**，位于 Agent / MCP 与原生协议之间。它只回答三个问题：

1. 这个端点是什么系统？（探测与解析）
2. 怎么建立一条已授权的活连接？（建连骨架）
3. 这条连接能调用哪些能力，调用结果如何回到上层？（能力门面与会话托管）

它**不**承载业务数据、**不**代理数据面流量、**不**做权限决策。

### 1.2 分层视图

```text
┌──────────────────────────────────────────────────────────────┐
│ Agent / Model                                                │
│   发起连接意图，拿到 sessionId 与能力入口                      │
├──────────────────────────────────────────────────────────────┤
│ MCP Layer（能力语义层，框架之外）                              │
│   tools/list · resources/list · tools/call                    │
│   capabilitiesEndpoint 由 MUCP 移交给它                        │
├──────────────────────────────────────────────────────────────┤
│ MUCP Runtime（接入控制层，本仓库）                             │
│   MucpSessionBuilder     唯一上层入口                         │
│   AbstractConnectionBuilder  PARSE→RESOLVE→PROBE→SETTLE→VERIFY→LOAD→CONNECT │
│   MucpDriver             建连 + 授权（骨架固定四步）             │
│   Connector              能力执行（骨架固定七步）               │
│   MucpSessionManager     会话注册与生命周期                     │
│   HandoffBridge          能力入口移交                          │
├──────────────────────────────────────────────────────────────┤
│ 原生协议层                                                    │
│   HttpURLConnection · JDBC · JSch · Jakarta Mail              │
└──────────────────────────────────────────────────────────────┘
```

### 1.3 控制面与数据面的硬边界

| | 控制面（MUCP） | 数据面（原生协议） |
|---|---|---|
| 生命周期 | 短，一次连接/一次调用 | 长，连接存活期间持续 |
| 频率 | 低 | 高 |
| 内容 | 端点事实、授权态、能力名、会话 id | SQL、页面正文、命令输出、邮件正文 |
| 谁发请求 | 驱动 / 连接器 | 连接器（用原生句柄） |
| MUCP 是否代理 | — | **禁止**。代理即退化为网关 |

`CapabilityInvocation.data` 是**一次能力调用的结果对象**，不是另开的数据面通道：
Web 域返回 `bodyPreview`（截断 2048 字节），数据库域返回最多 100 行结果，邮件域返回邮件列表。
原始响应仍留在原生句柄与调用现场，MUCP 不建立持续的数据面代理。
是否引入 `DataRef` 供跨进程 Adapter 分页拉取完整结果，属于后续扩展点，见 `extension-points.md`。

### 1.4 与策略层的关系

权限、审批、审计属于策略层，不属于 MUCP：

```text
Agent ──请求──▶ Policy Layer ──允许──▶ MUCP Runtime ──▶ Connector ──▶ Target
                    └──拒绝/审批──▶ 不进入 MUCP
```

MUCP 只提供 `highRisk()` 标记与审计日志，高危操作是否审批由上层决定。

---

## 2. 组件地图

### 2.1 包与职责

| 包 | 职责 | 核心类 |
|---|---|---|
| 根 | 配置容器与运行时开关 | `MucpConfig`, `RuntimeOptions`, `EndpointConfig`, `CredentialConfig`, `Main` |
| `spec` | L1 意图归一，唯一读取 `Properties` 的地方 | `EndpointSpec` |
| `resolver` | L2 事实合并、连接器发现、完整性校验 | `EndpointResolver`, `EndpointFacts`, `ConnectorRegistry`, `ServiceLoaderConnectorRegistry`, `IntegrityVerifier` |
| `url` | L3 唯一出 URL 的地方 | `MucpUrl` |
| `probe` | 只读探测与结论对象 | `ProbeEngine`, `DefaultProbeEngine`, `Probe`, `ConnectorProbe`, `TcpFingerprintProbe`, `ProbeVerdict`, `ProbeReport`, `ProbeRequest` |
| `catalog` | 目录模型与 YAML 加载 | `MucpCatalog`, `CatalogLoader`, `MucpDriverBinding`, `Fingerprints`, `VersionRange` |
| `module` | 四域声明式装配 | `ConnectorModule`, `WebModule`, `DatabaseModule`, `SshModule`, `MailModule`, `MucpAssembler` |
| `driver` | 驱动契约、注册与内置实现 | `MucpDriver`, `DriverRegistry`, `DefaultDriverRegistry`, `DriverDescriptor`, `MucpDriverManager`, `AbstractDriver`, `BuiltinWebDriver` 等 |
| `builder` | 建连编排与上层入口 | `AbstractConnectionBuilder`, `DefaultConnectionBuilder`, `MucpSessionBuilder` |
| `connector` | 能力契约、连接门面与内置连接器 | `Connector`, `MucpConnection`, `CapabilityStatement`, `AbstractConnector`, `DefaultConnection`, `DefaultCapabilityStatement`, `WebConnector` 等 |
| `auth` | 认证契约与状态机主架构 | `AuthFlow`, `AuthEngine`, `Principal`, `SecurityContext`, `AuthState`, `AuthScheme`, `AuthCarrier`, `AuthRequest`, `AuthMode`, `AuthStrategy`, `StrategyAuthFlow`, `AuthAttempt`, `AuthChallenge`, `AuthAnswer`, `AuthOutcome`, `AuthAttemptStore`, `Credential`, `CredentialVault` |
| `auth.cas` | CAS 自动化单点登录 | `CasAuthFlow`, `CasHttp`, `FormParser`, `TicketValidator`, `CookieJar`, `BrowserAdapter` |
| `auth.support` | 参数化策略模板与 mock 策略 | `AbstractAuthStrategy`, `FormLoginStrategy`, `TokenExchangeStrategy`, `BasicStrategy`, `PasswordStrategy`, `ApiKeyStrategy`, `MockAuthStrategy`, `DefaultAuthStrategies` |
| `auth.handshake` | 登录握手报文（策略内部） | `LoginForm`, `LoginResponse` |
| `message` | 协议消息与值对象 | `MucpSession`, `CapabilityInvocation`, `ConnectorManifest`, `CapabilityHint`, `Endpoint`, `CapabilityHandoff` |
| `session` | 会话注册与生命周期 | `MucpSessionManager`, `DefaultMucpSessionManager` |
| `handoff` | 能力入口移交 | `HandoffBridge`, `DefaultHandoffBridge` |
| `error` | 结构化错误 | `MucpException`, `MucpErrorCode` |
| `util` | 无状态工具 | `Ids`, `Hashes`, `JsonUtil`, `YamlConfigLoader` |

### 2.2 依赖方向（禁止反向）

```text
builder ──▶ driver ──▶ connector ──▶ auth
   │           │           │
   └──▶ session ──▶ message ──▶ url
                ▲
                └── message.MucpSession 只依赖 connector.MucpConnection（单向）
```

三条硬性约束：

- `auth` 不依赖 `connector`：授权回答"值从哪来、放哪里"，不认识连接类型；
- `connector` 不依赖 `builder` / `session`：连接器不创建会话、不管理生命周期；
- `message` 包里的 `MucpSession` 是**有行为的门面**（能 `invoke`），但只单向持有连接，不反向注册自己。

---

## 3. 对象模型与信息归属

### 3.1 三层参数模型

```text
EndpointSpec（L1 意图）
     │  三个工厂：of(hint,url,props) / of(url,props) / of(url)
     │  唯一读取 Properties；写控制字段
     ▼
EndpointFacts（L2 事实）
     │  每个字段一个生效值 + sources 来源
     │  merge(verdict, catalog) 是唯一改判入口
     ▼
MucpUrl（L3 传输格式）
     └── toUrl() 是唯一出 URL 的地方
```

**只允许三次转换**（`docs/docs/design-evolution.md` §5）：

| 编号 | 转换 | 位置 |
|---|---|---|
| T1 | hint / url / props → `EndpointSpec` | `EndpointSpec.of` |
| T2 | Spec → `EndpointFacts` | `EndpointResolver.resolve` |
| T3 | Facts → `MucpUrl` | `EndpointFacts.toUrl` |

`EndpointFacts.merge` 的改判规则：置信度 ≥70 改判；30–70 只补版本/首页；用户显式指定的字段永不被覆盖。

RESOLVE 产出的是**草稿 Facts**（字段带 `sources`）；`3' SETTLE` 调用 `merge(verdict, catalog)` 产出**定稿 Facts**，
之后 VERIFY / LOAD / CONNECT 只看定稿。两者是同一个类型、不同生命周期状态，不另设 `FactsDraft` 类。

探测证据**不编码进 URL**：`ProbeReport` 只把 `probeId / confidence / protocol` 三个只读标签写进 URL，
完整 `ProbeVerdict`（含 evidence）在编排期由 `AbstractConnectionBuilder.logBuilt` 输出；
需要长期留痕时覆写该方法接审计系统，连接对象不携带原始证据。

### 3.2 一次连接的完整对象链

| 对象 | 生命周期 | 持有什么 | 不持有什么 |
|---|---|---|---|
| `EndpointFacts` | 启动期算一次，运行期只读 | host / port / 系统 / 版本 / 首页 / 参数 / 来源 | 凭证原文、运行时开关 |
| `MucpUrl` | 建连输入，随连接存活 | 端点 + 控制参数 + 业务参数 | 凭证、授权态 |
| `Credential` | 建连期从 Vault 解析注入 | ref / type / username / secret（内存） | 不进入 Agent 上下文，不落日志 |
| `AuthState` | 建连时产生，续期时替换 | 方案 / 值 / 头名 / tokenRef / 有效期 | 凭证原文 |
| `SecurityContext` | 随连接存活 | 当前态 + 携带方式 + 模式 + 续期输入 + 回填出口 | 对外暴露凭证（无 getter） |
| `MucpConnection` | 会话期间 | 原生句柄 + `SecurityContext` + 元信息 + `sessionId` 字符串 | 不执行能力、不持有会话对象或注册表 |
| `CapabilityStatement` | 每次调用新建 | 绑定一条连接 | 不跨连接复用 |
| `CapabilityInvocation` | 每次调用返回 | 能力名 / 成功标志 / 本次结果 data / 审计字段 | 持续的数据面通道 |
| `MucpSession` | 会话期间 | 会话元信息 + 一条活连接 | 不持有注册表（所以 `close` 在管理器） |

### 3.3 唯一写入点矩阵

| 信息 | 写入点 | 读取点 |
|---|---|---|
| 控制字段（connector/system/version/auth/driver/credential） | `EndpointSpec` 工厂 | Facts → URL |
| 生效值 | `EndpointFacts.merge` | 全局 |
| 探测证据 | `ProbeVerdict` | `ProbeReport`（URL 快照） |
| 授权值 | `AuthStrategy.login` / `renew` | `SecurityContext.state()` |
| 授权位置 | `AuthCarrier.carry` | `AuthRequest` |
| 会话 id | `MucpSessionManager.open` | `DefaultConnection.attachSessionId` → `AbstractConnector.record` |
| 审计字段 | `AbstractConnector.record` | `CapabilityInvocation` |

---

## 4. 七阶段执行流

`AbstractConnectionBuilder.build` 是 `final` 的编排骨架。启动期还有一次 ASSEMBLE。

| 阶段 | 执行者 | 输入 → 输出 | 失败语义 |
|---|---|---|---|
| 0 ASSEMBLE | `MucpAssembler` | 代码声明的四域模块 → 合并进目录 | 校验失败启动即报错 |
| 1 PARSE | `EndpointSpec.of` | hint/url/props → Spec | `MUCP_URL_INVALID` |
| 2 RESOLVE | `EndpointResolver` | Spec → FactsDraft（查目录、合并策略） | `MUCP_PROTOCOL_UNKNOWN` |
| 3 PROBE | `ProbeEngine` | FactsDraft → `ProbeVerdict`（只读） | 探测失败不阻断，落 unknown |
| 3' SETTLE | `AbstractConnectionBuilder.settle` | (Draft, Verdict) → Facts 定稿 | 不抛错；merge 是唯一改判点 |
| 4 VERIFY | `IntegrityVerifier` | 定稿 Facts 的驱动描述 → 哈希/签名校验 | `MUCP_CONNECTOR_INTEGRITY_FAILED` |
| 5 LOAD | `MucpDriver.load` | 驱动类名 → `Class<?>`（缓存一次） | 类加载失败 → 建连失败 |
| 6 CONNECT | `AbstractDriver.getConnection` | URL + Credential → `MucpConnection` | `MUCP_AUTH_*` |
| 7 SESSION | `MucpSessionManager.open` | Connection → `MucpSession` | `MUCP_SESSION_EXPIRED` |

**关键边界**：编排层（阶段 1–5）不调用 `Class.forName`，也不执行 `MucpDriverManager.loadDriver`。
底层驱动类的加载只发生在阶段 6 的 `MucpDriver.getConnection` 内部，且只加载一次——
`CountingDriver` 契约测试锁定这一点（`loadCallsAtConnect == 1`、`loadCalls == 1`）。

`?auth=` 不是第 8 个阶段：它是建连输入，在阶段 6 的 AUTH 子步骤里消费。

---

## 5. 建连骨架：驱动侧四步

### 5.1 唯一入口

`AbstractDriver.getConnection` 是 `final`，流程固定：

```java
public final MucpConnection getConnection(MucpUrl url, Credential credential) throws MucpException {
    Class<?> driverClass = load();                                   // 1 LOAD
    Object handle = openNative(driverClass, url, credential);         // 2 CONNECT：子类唯一钩子
    SecurityContext auth;
    try {
        auth = authenticate(url, credential, handle);                 // 3 AUTH：final，无条件执行
    } catch (MucpException e) {
        close(handle);                                                // 认证失败回收句柄
        throw e;
    } catch (RuntimeException e) {
        close(handle);
        throw new MucpException(MUCP_AUTH_FAILED, "...", e);
    }
    return newConnection(url, handle, auth);                          // 4 包装
}
```

`authenticate` 与 `newConnection` 都是 `final`。驱动只能交原生句柄、只能通过 `authMode()` 声明跳过，
**在类型层面无法拼出一个绕过授权的连接**。mock 也不例外：它走的是 `MockAuthStrategy`，不是 `authenticate` 的覆写。

### 5.2 AUTH 子步骤

```java
protected final SecurityContext authenticate(MucpUrl url, Credential credential, Object handle)
        throws MucpException {
    AuthMode mode = authMode();
    if (mode == AuthMode.NONE) {
        return SecurityContext.none();
    }
    if (mode == AuthMode.EMBEDDED) {
        return SecurityContext.embedded(embeddedState(url, credential));
    }
    AuthStrategy strategy = strategyFor(url);                       // mock → URL → 域默认 → none
    SecurityContext authenticated = SecurityContext.login(
            strategy.login(url, credential), strategy, url, credential);
    return adopt(handle, authenticated, credential);
}
```

返回 `SecurityContext` 值：活状态由 `SecurityContext.stateSource` 提供（`with(source, sink)` 接进句柄），
外层再包 `Supplier<SecurityContext>` 不会多表达任何东西，只会多一次间接。

`strategyFor()` 在 `runtime.isMock()` 时返回 `MockAuthStrategy`：固定 Cookie 串、不发登录请求。
它是授权子系统里的策略，不接触连接与请求；LIVE 与 mock 走同一条骨架路径。

### 5.3 三种授权模式

| 模式 | 含义 | 内置驱动 | 会话记录 |
|---|---|---|---|
| `LOGIN`（默认） | 解析策略 → `login` → 可填充授权态 | Web | `form-cookie` / `token-header` 等 |
| `EMBEDDED` | 认证已在原生建连中完成，只登记结果 | 数据库 / SSH / 邮件 | `password`，`passwordref://…` |
| `NONE` | 显式不认证 | 测试夹具 `CountingDriver` / `TestDriver` | `none` |

**跳过授权是一次声明，不是一次遗漏**：改 `authMode()` 才跳过，且会留在会话审计里。

内置驱动的实际负担：

| 驱动 | `openNative` | `authMode` | 额外代码 |
|---|---|---|---|
| Web | `new WebSession(url)` | 默认 LOGIN | `adopt`：Cookie 入容器 + 接上实时读写 |
| Database | `DriverManager.getConnection(...)` | EMBEDDED | 无 |
| SSH | `jsch.getSession(...).connect()` | EMBEDDED | 无 |
| Mail | `store.connect(...)` | EMBEDDED | 无 |

Web 驱动的 `adopt` 是整个体系里唯一把授权态接进句柄的地方：

```java
WebSession session = (WebSession) handle;
session.login(auth.snapshot(), auth.strategy(), credential);
return auth.with(session::authState, session::refresh);
```

`with(source, sink)` 给上下文接上"从哪读"和"往哪写"，续期因此不需要认识 `WebSession`。

### 5.4 新驱动的最小实现

```java
@MucpDriverBinding(id = "mq-driver", connector = "mq-connector", defaultDriver = true)
public class MqDriver extends AbstractDriver {
    public String id() { return "mq-driver"; }
    public String connectorType() { return "mq-connector"; }
    protected String defaultDriverClass() { return "com.acme.MqClient"; }

    protected Object openNative(Class<?> clazz, MucpUrl url, Credential c) throws MucpException {
        return ((MqFactory) newInstance(clazz)).create(url.getHost(), url.getPort());
    }
    protected void closeNative(Object handle) { ((MqHandle) handle).close(); }
}
```

**零行授权代码**即获得：`?auth=` 解析、域默认兜底、策略执行、`SecurityContext` 装配、审计字段。
要关掉写 `authMode() → NONE`；要改成协议内认证写 `EMBEDDED`。

---

## 6. 能力调用骨架：连接器侧七步

### 6.1 唯一入口

`AbstractConnector.invoke` 是 `final`：

```java
public final CapabilityInvocation invoke(MucpConnection connection, String capability,
                                         Map<String, String> params) throws MucpException {
    // 1 连接校验：非 null、未关闭
    // 2 能力名校验：manifest.capabilityHint
    // 3 参数校验：validate() 钩子
    AuthRequest request = request(connection, capability, safeParams);   // 4 组请求
    if (request != null) carryAuth(connection, request);                  // 5 授权携带（骨架固定）
    CapabilityInvocation result = execute(connection, capability, safeParams, request); // 6 执行
    int rejection = authRejectionStatus(result);
    if (rejection == 403) {                                                // 7a 权限不足，不续期
        return record(connection, capability, forbidden(capability, result), started);
    }
    if (rejection == 401 && renew(connection)) {                           // 7b 凭证过期，重试一次
        // 重建请求 → 重新携带 → 再执行一次；仍 401 则明确失败
    }
    return record(connection, capability, result, started);               // 回填 + 审计
}
```

加上"过期预续期"（在组请求前）和校验拆分，完整顺序是：

```text
连接校验 → 能力名 → 参数 → 过期预续期 → request → carryAuth
        → execute → 401/403 判定 → 403 直接失败 / 401 续期重试一次 → record
```

### 6.2 钩子清单

| 钩子 | 默认 | 谁覆写 | 说明 |
|---|---|---|---|
| `supports(cap)` | 按 manifest 能力名 | 不用写 | 清单为空时放行，兼容旧连接器 |
| `validate(cap, params)` | `null`（通过） | Database / SSH | 返回错误文本即失败，不抛异常 |
| `authExpiring(conn)` | 读 `state().expired()` | 不用写 | 有策略且已过期才预续 |
| `request(conn, cap, params)` | `null` | Web | 返回 `null` 表示本域没有可填充请求 |
| `carryAuth(conn, req)` | `final`，调 `auth().carry` | 不可覆写 | 骨架固定执行 |
| `execute(conn, cap, params, req)` | 桥到旧三参数 | 四个内置连接器 | 发一次请求 |
| `authRejected(result)` | data.status == 401 | 一般不用 | 403 不算过期，骨架直接失败不续期 |
| `renew(conn)` | 调 `auth().renew()` | 一般不用 | 无策略时空操作 |
| `record(...)` | `private` | 不可覆写 | 回填 sessionId/connectorId/耗时 + 审计 |

旧的三参数 `execute` 保留为兼容桥，第三方连接器不会因这次改造编译失败。

### 6.3 WebConnector 的职责收缩

改造前 `WebConnector` 自己做：能力名判断、参数取值、mock 分支、过期续期、Cookie 生成、
`carryAuth`、发请求、401 重试、结果包装。

改造后只剩两个钩子：

| 方法 | 内容 |
|---|---|
| `request()` | 组装 method / target / 会话 Cookie；**不接触 token** |
| `execute(..., auth)` | 用 `auth.resolvedTarget()` / `auth.headers()` 发一次 HTTP 往返，包装 `Page` |

`renewIfExpired()`、`renew()`、`authorize()`、`send()` 里的 `carryAuth()` 全部消失。
401 重试由骨架统一做，Web 的 `execute` 把 status 放进 `data`，骨架的 `authRejected` 就能识别。

### 6.4 新连接器的最小实现

```java
public class MqConnector extends AbstractConnector {
    public MqConnector() { super("mq-connector"); }
    public String id() { return "mq-connector"; }

    public ProbeVerdict probe(EndpointFacts facts) { /* 只读探测 */ }
    public CapabilityHint describeCapabilities(Endpoint endpoint) { /* 能力线索 */ }

    protected AuthRequest request(MucpConnection c, String cap, Map<String,String> p) {
        AuthRequest req = AuthRequest.of("GET", target(c, p));
        // 只写请求骨架；授权值由骨架填
        return req;
    }

    protected CapabilityInvocation execute(MucpConnection c, String cap,
                                           Map<String,String> p, AuthRequest req) {
        // 用 req.target()/headers() 发请求；不认识任何授权方案
        return CapabilityInvocation.ok(cap, data);
    }
}
```

**零行授权代码**即获得：能力校验、参数校验入口、授权填充、过期预续期、401 重试、403 明确失败、审计回填。
契约测试 `newConnectorInheritsFullInvokePipelineFromSkeleton` 用一个只实现两个钩子的夹具锁定这一点。

### 6.5 401 / 403 的精确语义

**401 = 凭证过期，可续期**：

1. 第一次 `execute` 返回 `data.status = 401`，`authRejected(result) = true`；
2. 骨架调 `renew()`，通过 `SecurityContext` 调策略 `renew`，结果回填句柄；
3. 骨架重新 `request()`（拿到新 Cookie / 新签名）、重新 `carryAuth()`，再执行一次；
4. **只重试一次**；第二次不再是 401 就以第二次结果为准；
5. 第二次仍 401 时，骨架返回 `MUCP_AUTH_FAILED` 失败并在 error 中保留 `first=401, second=401`；
6. `renew()` 返回 `false`（无策略 / 失败）时保留第一次结果，不重试。

**403 = 已认证但无权限，不续期**：骨架直接返回 `CapabilityInvocation.fail`，error 标明
`MUCP_AUTH_FAILED: 权限不足 (HTTP 403)`，原始 data 保留供排障；一次 renew 都不做。
这样"续期失败"和"权限不足"在审计里不会长得一样。

---

## 7. 授权子系统

### 7.1 四个正交维度

| 维度 | 回答的问题 | 承载类型 | 开放程度 |
|---|---|---|---|
| 取值 | token / cookie 从哪来 | `AuthStrategy#login` | 唯一必答的可编程面 |
| 方案 | 这是哪种授权 | `AuthScheme`（7 个值） | 枚举，不开放 |
| 携带 | 值放哪里 | `AuthCarrier` / `AuthRequest` | 可选扩展点 |
| 续期 | 过期后怎么再来 | `AuthStrategy#renew` + `SecurityContext#renew` | 有默认实现 |

`AuthScheme`：`COOKIE(form-cookie)` / `BEARER(token-header)` / `BASIC(basic)` /
`API_KEY(api-key)` / `PASSWORD(password)` / `CUSTOM(custom)` / `NONE(none)`。
`of(String)` 精确匹配，未知值抛异常——不再用 `contains` 猜。

**`CUSTOM` 必须配自定义 `AuthCarrier`**：否则 `SchemeCarrier` 会抛 `MUCP_AUTH_FAILED`，
不会静默发出一个没带授权值的请求。策略的 `carrier()` 默认按方案查表，自定义携带方式必须显式覆写它。

### 7.2 策略 SPI：一个必答方法

```java
public interface AuthStrategy {
    String id();
    AuthState login(MucpUrl url, Credential credential) throws MucpException;
    default AuthState renew(MucpUrl url, Credential c, AuthState expired) {
        return login(url, c);                 // 默认再取一次
    }
    default boolean highRisk() { return false; }
    default AuthCarrier carrier() { return AuthCarrier.byScheme(); }
}
```

内置的五个策略都是"模板 + 默认参数"：

```java
DefaultAuthStrategies.FORM_COOKIE ==
        new FormLoginStrategy("form-cookie", FormLoginOptions.defaults());
```

配置只换参数，不换模板：

```yaml
authStrategies:
  - id: corp-sso
    template: form-login
    options:
      loginPath: /sso/login
      usernameField: loginName
      scheme: cookie
    fields:  { rememberMe: "1" }
  - id: acme-device
    class: com.acme.DeviceFlowStrategy      # 没有模板覆盖时才写类
```

### 7.3 携带扩展点

```java
public interface AuthCarrier {
    void carry(AuthRequest request, AuthState state) throws MucpException;
    static AuthCarrier byScheme() { return SchemeCarrier.INSTANCE; }
}
```

`AuthRequest` 协议中立，暴露四个可写面：`method` / `target` / `headers` / `query`，
`resolvedTarget()` 把 query 拼进目标地址。这让签名策略能读到 method 与 target：

```java
AuthCarrier hmac = (req, state) -> {
    req.header("X-Date", date);
    req.header("Authorization", "HMAC " + sign(req.method(), req.target(), date, state.value()));
    req.query("sig", signature);
};
```

默认实现遇到 `CUSTOM` 直接抛 `MUCP_AUTH_FAILED`，不会静默发出未授权请求。

### 7.4 续期闭环：SecurityContext

`SecurityContext` 是"建连那一刻授权结果的完整封装"：

| 字段 | 用途 |
|---|---|
| `state` | 建连时快照（初始化句柄用） |
| `stateSource` | 实时读源（`Supplier`） |
| `stateSink` | 续期回填出口（`Consumer`） |
| `carrier` / `mode` | 携带方式与审计模式 |
| `strategy` / `url` / `credential` | 续期全部输入（凭证无 getter） |

```java
public AuthState renew() throws MucpException {
    if (strategy == null || url == null) return state();   // 无条件可调用
    AuthState now = state();
    AuthState next = strategy.renew(url, credential, now);
    if (next != null && stateSink != null) stateSink.accept(next);
    return next == null ? now : next;
}
```

因此骨架连接器只需要 `connection.auth().renew()`；`WebSession` 不再是唯一知道怎么续期的地方，
"续期能力"对所有域一视同仁。

### 7.5 策略解析链

```java
AuthStrategy resolve(MucpUrl url) {
    if (url.getAuth() 非空) return get(url.getAuth());        // 取不到就抛，不降级
    String domain = catalog.defaultAuth(url.getConnectorId());
    return domain == null ? NoAuth.INSTANCE : get(domain);    // 末段必须是无认证
}
```

四层来源，后覆盖前：`内置模板 < SPI 文件 < 配置 < 代码 register()`。
配置层在首次 `get` 时才实例化（构造器里 `Class.forName` 会让一个拼错的类名炸掉整个启动）。

### 7.6 凭证安全

- `Credential` 只在建连期由 `CredentialVault` 解析注入，不写进 URL、日志、`describe()`；
- 会话与审计里只出现 `tokenRef` / `sessionref://` / `passwordref://` / `mailref://` 这类**定位符**；
- `MockCredentialVault` 在 mock 模式下返回占位值；
- `SecurityContext.describe()` 只输出 `mode + state.describe()`，不含凭证。

---

## 8. 连接、能力、会话的边界

### 8.1 JDBC 映射

| JDBC | MUCP | 说明 |
|---|---|---|
| `Driver` | `MucpDriver` | 注册 + 建连，固定四步模板 |
| `DriverManager` | `MucpDriverManager` / `DriverRegistry` | 静态表 + 目录注册 |
| `Connection` | `MucpConnection` | 只管连接与关闭，持有原生句柄，交出授权上下文 |
| `Statement` | `CapabilityStatement` | 持有连接，`invoke` / `capabilities` / 独立 `close` |
| `ResultSet` | `CapabilityInvocation` | 一次调用的结果对象（Web 域按预览截断） |

### 8.2 MucpConnection 的方法面

```text
id() url() endpoint() systemType() connectorType() system()
auth()  authState()                        // 授权只交出上下文，不摊平字段
sessionId()  nativeHandle()  statement()
isOpen()  close()
```

**没有 `invoke`、没有 `capabilities()`**：连接不是能力入口。能力必须经过
`connection.statement().invoke(...)`，这样每次调用都有独立的 statement 生命周期与审计。

### 8.3 会话是门面，管理器是注册表

| | 职责 | 方法 |
|---|---|---|
| `MucpSession` | 操作门面 | `invoke(cap, params)` / `capabilities()` / `connection()` |
| `MucpSessionManager` | 注册与生命周期 | `open` / `get` / `close` / `closeAll` / `activeCount` / `sessionIds` |

调用路径只有一条：`manager.get(id).invoke(...)`，门面糖是 `builder.session(id)`。
管理器上**没有** `invoke(id, ...)` 与 `connection(id)`——那两条并行通道已删除。

`close` 留在管理器的原因：TTL 回收与 `closeAll` 需要注册表；若 `session.close()` 要真正注销，
会话必须反向依赖管理器，形成分层倒置。调用方写 `manager.close(session.getSessionId())`。

`MucpSession` 与 `MucpConnection` 是单向引用：**会话持有连接**用于能力调用；连接只持有
`sessionId` 字符串用于审计回填，不持有会话对象。会话注册时由 `MucpSessionManager` 把 id
写进连接，连接不反向注册自己，对象图是 DAG。

---

## 9. 注册与发现

| 机制 | 发现对象 | 来源 |
|---|---|---|
| `META-INF/services/...module.ConnectorModule` | 连接器域声明（protocols / systemTypes / auth 默认 / capability） | 四类模块 + 第三方 jar |
| `META-INF/services/...resolver.Connector` | 连接器实现 | SPI |
| `META-INF/services/...auth.AuthStrategy` | 授权策略 | SPI |
| `MucpCatalog` | 驱动绑定、指纹、策略参数、端点 | YAML + 代码声明 |
| `DriverRegistry` | `MucpDriver` 实例 | 内置注册 + 目录 + 代码 + Spring Bean |

`MucpAssembler` 在启动期把代码声明的四域模块合并进目录，然后 `catalog.validate()` 校验
驱动绑定、id 唯一性与默认驱动唯一性——代码声明的连接器不会指向不存在的域。

---

## 10. 配置模型

### 10.1 两个对象，不是五个职责

| 对象 | 回答的问题 | 典型字段 |
|---|---|---|
| `MucpConfig` | 连什么、用什么凭证、什么策略 | catalog / endpoints / credentials / authStrategies |
| `RuntimeOptions` | 怎么运行 | `mock`（默认 `false`）/ requestTimeoutMs / sessionTtlMs / 签名密钥 |

运行时开关**不写进 URL**：同一个目标在 mock 与 LIVE 下是同一个传输格式。
默认 LIVE：安全敏感系统的默认值不该是"静默返回假数据"。内置演示目录 `mucp-default.yml`
与 sample 的 `application.yml` 显式写 `mock: true`，演示无需改配置；生产接入必须显式声明。

### 10.2 mock 的精确含义

`mock = true` 时：

- 驱动不建真实句柄（Web 仍建空 `WebSession` 容器），`openNative` 返回假句柄；
- 授权照走 final 骨架，只是 `strategyFor()` 换成 `MockAuthStrategy`：
  固定 Cookie `mucp-mock-session=1`，**不发登录请求**，但同样进 `SecurityContext` 与会话审计；
- 连接器不发包，返回内置的预览数据；`carryAuth` / `record` 仍在骨架里执行。

`mock = false` 时走真实链路：`strategy.login` → `AbstractAuthStrategy.submit` 发真实 HTTP POST。
LIVE 分支不是死代码，有本地 HTTP 服务实测验证（`POST /login` 收到表单体，返回 `Set-Cookie`）。

**没有任何驱动通过覆写 `authenticate` 跳过授权**：mock 是策略层的装饰，不是驱动的分支。

---

## 11. 错误模型

| 错误码 | 含义 | 可重试 |
|---|---|---|
| `MUCP_URL_INVALID` | URL 非法 | 否 |
| `MUCP_EP_NOT_REACHABLE` | 端点不可达 / 超时 | 是 |
| `MUCP_PROTOCOL_UNKNOWN` | 无法识别协议 | 否（可人工指定连接器） |
| `MUCP_CONNECTOR_NOT_FOUND` | 未找到连接器 | 否 |
| `MUCP_CONNECTOR_INTEGRITY_FAILED` | 哈希/签名校验失败 | 否 |
| `MUCP_AUTH_REQUIRED` | 需要凭证 | 否 |
| `MUCP_AUTH_FAILED` | 认证失败 | 否 |
| `MUCP_SESSION_EXPIRED` | 会话已过期 / 连接已关闭 | 是 |
| `MUCP_CAPABILITY_HANDOFF_FAILED` | 能力移交失败 | 是 |
| `MUCP_CAPABILITY_NOT_SUPPORTED` | 连接器不支持该能力 | 否 |

约定：骨架统一包裹授权异常（`MUCP_AUTH_FAILED`），驱动不各自决定错误码；
能力执行失败用 `CapabilityInvocation.fail(...)` 返回结果对象，而不是抛异常——
调用方拿得到 `error` 与 `connectorId`，审计也不会丢。

---

## 12. 扩展指南（step by step）

### 12.1 加一个授权策略（L2，不写 Java）

在 `authStrategies` 写 `template: form-login` + `options`；参数覆盖模板默认值。
需要协议级差异时才 `implements AuthStrategy`（一个 `login` 方法），
或继承 `FormLoginStrategy` 覆写 `preLogin` / `submit` / `postLogin` 中的一个。
需要新携带方式时覆写 `carrier()`，返回自己的 `AuthCarrier`。

注册三选一：SPI 文件、Spring Bean、配置 `class`。

### 12.2 加一个驱动

1. 继承 `AbstractDriver`；
2. 实现 `openNative` 与 `closeNative`（唯一必答的两件事：怎么建句柄、怎么关）；
3. 加 `@MucpDriverBinding(id, connector, defaultDriver)`；
4. 需要跳过授权时写 `authMode()`；需要协议内认证时写 `embeddedState()`；
5. 只有在授权态会随续期变化时才写 `adopt()`（接 `with(source, sink)`）。

### 12.3 加一个连接器

1. 继承 `AbstractConnector`，构造器传 manifest id；
2. 实现 `probe` 与 `describeCapabilities`（契约必答）；
3. 有可填充请求时实现 `request()`；没有就让它默认返回 `null`；
4. 实现四参数 `execute()`，只用 `AuthRequest` 的描述发请求；
5. 必填参数在 `validate()` 里返回错误文本；
6. 在 manifest 的 `capabilityHint` 里声明能力名，骨架的 `supports()` 才有依据。

### 12.4 加一个新域（完整闭环）

`ConnectorModule` 子类声明 protocols / systemTypes / capability / 默认 auth →
`MucpAssembler` 启动期并入目录 → 驱动注册表绑定驱动 →
目录指纹决定 PROBE 置信度 → 命令空间 `mucp:<域>://...` 进入七阶段。
无需修改 `AbstractConnectionBuilder`、`AbstractDriver` 或 `AbstractConnector` 中的任何一行。

---

## 13. 并发与线程安全

| 组件 | 实例数 | 约束 |
|---|---|---|
| `Connector` | 共享单例 | **不持有连接、不缓存请求状态**；每次调用只用入参 |
| `MucpDriver` | 共享单例 | `loadedClass` 用 `volatile` + 缓存；建连只加载一次 |
| `WebSession` | 每连接一个 | 独立 `CookieManager`，不调用全局 `CookieHandler.setDefault`；状态字段 `volatile` |
| `DefaultConnection` | 每会话一个 | `AtomicBoolean closed` 保证 `close` 幂等 |
| `MucpSessionManager` | 单例 | 会话表并发访问；TTL 回收与 `closeAll` 由注册表统一做 |
| `SecurityContext` | 随连接 | 不可变字段 + 外部句柄承载可变状态 |

**最容易踩的坑**：把授权态复制到连接对象里。续期后会出现两份 token 不一致。
正确做法是连接持有 `SecurityContext` 值，由它的 `stateSource` 实时读句柄；连接本身不判断句柄类型。

---

## 14. 测试策略

| 层次 | 代表用例 | 锁定什么 |
|---|---|---|
| 参数模型 | `EndpointFactsMergeTest`（4） | 改判规则、显式字段不被覆盖、params/path 透传 |
| 启动装配 | `ModuleAssemblyTest`（3） | 四域模块自动注册、驱动绑定有效 |
| 类加载时机 | `builderDoesNotPreloadDriverClass` | 编排层零 `Class.forName`，建连时恰好一次 |
| 授权携带 | `authCarrierFillsBySchemeAndAcceptsCustomCarrier` | 四种默认方案 + 自定义多头/query + CUSTOM 报错 |
| 解析链 | `authStrategyResolvesExplicitThenDomainThenNone` | 显式 → 域默认 → NoAuth，未知 id 报错 |
| 配置覆盖 | `configuredTemplateOverridesBuiltinWithoutNewClass` | 配置层覆盖同名内置策略 |
| 驱动骨架 | `customDriverInheritsAuthPipelineFromSkeleton` | 新驱动零代码获得 LOGIN 模式完整流程 |
| 连接器骨架 | `newConnectorInheritsFullInvokePipelineFromSkeleton` | 新连接器零授权代码获得填充/校验/审计 |
| 续期闭环 | `authContextRenewsAndWritesBackToHandle` | 策略被调用、结果回填句柄、连接读到最新态 |
| LIVE 登录 | 本地 HTTP 服务实测（一次性验证） | final 骨架 + LIVE 策略真的发出 POST |
| mock 授权 | `mockUsesStrategyWithoutOverridingAuthenticate` | mock 走策略装饰，不覆写 AUTH 步骤 |
| 会话 DAG | `connectionHoldsSessionIdNotSessionObject` | 连接不持有会话对象 |
| 401/403 | `authRejectionOnlyRetriesOn401` | 403 不续期，二次 401 明确失败 |

当前规模：**75/75 通过**（mucp 67 + sample 8）；`Main --brief` 4/4。

---

## 15. 关键设计决策与反例

| 决策 | 理由 | 反例（明确不做） |
|---|---|---|
| 授权进建连骨架，驱动只交句柄 | 新域不会"连固定流程都没有" | 让每个驱动自己决定要不要登录 |
| `newConnection` / `invoke` 为 `final` | 调用契约与审计不可绕过 | 允许子类直接拼连接或跳过审计 |
| 携带方式做扩展点 | 签名、多头、query 需要 method/target | 往 switch 里加第六个分支 |
| `AuthScheme.of` 精确匹配 | 拼错必须暴露 | `contains("cookie")` 猜测 |
| 续期闭包进 `SecurityContext` | 连接器不认识 `WebSession` | 连接器 `instanceof` 探测句柄类型 |
| 能力执行进结果对象 | 失败也有审计字段 | 用异常传递全部能力失败 |
| `close` 在管理器 | TTL 与 closeAll 需要注册表 | `session.close()` 反向依赖管理器 |
| 配置层懒实例化 | 一个类名拼错不炸启动 | 构造器里 `Class.forName` |
| 上下文字段单一写入点 | 避免两份状态不一致 | 连接里复制一份 token |
| `LOGIN` 为默认模式 | 能力默认存在，跳过需声明 | 默认 `NONE`，新域悄悄没有授权 |

### 15.1 一处有意的行为变化

`LOGIN` 是默认，所以在已声明域默认的连接器下，驱动不写 `authMode()` 就会执行登录。
测试夹具 `CountingDriver` 原本只验证类加载，改造后真的发了一次登录请求，
因此显式声明了 `NONE`。对第三方驱动，这是"能力默认存在"的代价。

---

## 16. 已知边界

- `MucpDriverManager.loadDriver` 保留为外部兜底入口，但七阶段流程不调用它。
- `MucpConfig` / `MucpUrl` / `MucpSession` / `MucpException` 的 `Mucp` 前缀保留：这是命名空间隔离，不是层次标记。
- `auth.handshake` 里的 `LoginForm` / `LoginResponse` 是策略内部报文，不是公开契约。
- 连接器 manifest 里的 `capabilityHint` 为空时 `supports()` 放行，交由子类拒绝——兼容旧连接器，但也意味着新连接器应当声明能力名。
- 默认 `mock=false`；内置演示配置显式开启 `mock: true`，生产接入保持 LIVE。
- 本框架只提供能力入口与会话，`tools/list` / `resources/list` 等 MCP 语义由框架外的 Adapter 实现。
- 后续扩展点（Observability、DataRef、能力版本化等）见 `extension-points.md`。
