# MUCP 认证设计：从"一次登录一条连接"到身份 / 会话 / 资源 / 能力四层模型

> 文档状态：**设计说明（核心已落地于 2.0.0）**。最后更新：2026-12-16。  
> 与现状文档分工：`architecture.md` / `architecture-flow.md` 描述"系统现在怎么工作"，
> 本文记录**设计论证**——为什么这样拆、兼容性怎么保证、认证流程怎么走。
>
> **术语约定**：文中的"v1"指演进前的单步登录模型（1.x），"v2"指认证状态机模型。
> 两者是**设计阶段**的对比，不是代码里的两套包。2.0.0 已把"v2"认证模型（`AuthFlow` /
> `SecurityContext` / CAS）作为**唯一主架构**落地：驱动建连、连接持有、连接器续期全部直接走它，
> 旧的"v1 兼容层"和旁挂的 `v2` 包均已移除。下文对比表格保留作设计依据。

---

## 0. 结论先行

v2 不是给 v1 打补丁，而是把 v1 里挤在"连接"一个对象里的四个概念拆开：

| v1 里挤在一起                  | v2 拆成                                                                    |
| ------------------------- | ------------------------------------------------------------------------ |
| 连接 = 身份 + 授权态 + 原生句柄 + 会话 | `Principal`（身份） / `SecurityContext`（授权态） / `Lease`（句柄租约） / `Session`（会话） |
| `login()` 一次调用 = 认证       | `AuthFlow` 五阶段状态机（可挂起、可跨请求、可多步）                                          |
| `Map→Map` 同步结果            | `CapabilityDescriptor` + `Result`（sync / stream / async）+ `DataRef`      |

**兼容的答案是：v1 恰好等于 v2 的一组默认配置**——`ResourcePool` 设成独占单连接、`AuthFlow` 设成零挑战的单步流、  
`SecurityContext` 冻结成 `AuthState`。因此 v2 不是重写 v1，而是在 v1 那三条 final 骨架之外**加一层内核 + 一层薄适配**。  
老 URL、老 SPI、老 REST 端点、75 个测试全部保留。

**SSO / 验证码能解的根本**：把"一次同步 `login()`"改成"`prepare → challenge →（跨请求）resume → verify`"的挂起恢复协议，  
中间态存进带 TTL、一次性消费的 `AuthAttemptStore`。这样认证不再占用线程、不依赖请求亲和性，也不把验证码 / 跳转硬塞进 `login()`。

---

## 1. 为什么需要 v2：v1 的三个本质限制

v1 把"解析目标 → 登录一次 → 拿一个原生句柄 → 会话内调用能力"做成了闭环，这是它的价值。  
问题不在代码质量，而在**抽象层次**：连接被定义成"已认证句柄"，于是四件事绑死。

### 1.1 限制一：连接数量随身份线性爆炸

- 一个端点只产出一个句柄，会话与句柄一一绑定（`MucpSession` 持一条 `MucpConnection`）。
- 没有池、租约、共享；同一身份访问 10 个端点建 10 条长连接，换身份再乘一遍。
- 结果：连接数 ≈ 端点数 × 身份数，无法设上限。

### 1.2 限制二：认证表达力 = "一次提交拿一个态"

`AuthStrategy.login(MucpUrl, Credential) → AuthState` 是**同步单返回值**函数。它表达不了：

| 认证形态            | 为什么 `login()` 装不下                 |
| --------------- | --------------------------------- |
| OIDC / SAML SSO | 要 302 跳 IdP、用户在外站登录、另一请求带 code 回调 |
| 验证码 / OTP       | 第一次提交只出挑战，第二个请求才提交答案              |
| MFA / TOTP      | 密码通过后还要第二因子，多次往返                  |
| 设备授权码           | 轮询 token 端点直到用户确认                 |
| 客户端证书（mTLS）     | 认证发生在 TLS 握手，不是报文填充               |

硬塞进 `login()` 会变成"函数内部阻塞等回调"或"隐式静态 Map 存中间态"——前者耗尽线程，后者制造并发串号（等价于早期  
`CookieHandler.setDefault` 那种 JVM 全局状态问题）。

### 1.3 限制三：能力形状 = 一次请求一次同步返回

`Map<String,String> → CapabilityInvocation.data(Object)` 假设"调用即返回完整结果"。装不下：

- Kafka 消费、Redis 订阅、邮件 IDLE：长连接 / 游标 / 推送；
- 文件传输、大结果集：分块、`DataRef`、流式；
- 异步任务：`async` 提交后立即返回句柄，稍后取结果。

### 1.4 这些不是 bug

v1 在它的边界内是自洽且经过验证的（83 个测试、8 个 LIVE 场景）。v2 只针对**边界之外**的需求；  
在边界之内，v2 必须表现得和 v1 一模一样——这是第 2 章兼容契约的出发点。

---

## 2. 兼容契约：v1 是 v2 的一组默认配置

这一章是整份设计的地基。若兼容不成立，v2 就是另一个项目，而不是演进。

### 2.1 兼容三原则

1. **不改公开签名**：`MucpSessionBuilder.build/connect`、`MucpSession.invoke`、`MucpConnection.statement()`、  
   `AuthStrategy`、`MucpDriver`、`ConnectorModule`、`?auth=` URL 参数——一个都不动。
2. **不加分支到 final 骨架**：老流程和新流程共用同一套骨架；差异通过**配置 + 适配实现**注入，  
   不在 `AbstractDriver` / `AbstractConnector` 里写 `if (v2)`。
3. **默认行为逐字等价**：v2 的默认配置跑出来的连接数、授权模式、错误码、审计字段与 v1 完全一致。

### 2.2 等价映射表

| v1 概念                                        | v2 对应                                       | 兼容配置（v1 预设）                                                  |
| -------------------------------------------- | ------------------------------------------- | ------------------------------------------------------------ |
| `MucpConnection`（一条已认证句柄）                    | `Lease` + `SecurityContext`                 | `leaseMode=EXCLUSIVE`、`pool.maxSize=1`、`sharing=NONE`        |
| `MucpSession`（一条连接 + 元信息）                    | `Session`（Principal + Policy + Leases）      | `Session.leases` 只放一条，生命周期同 v1                               |
| `Credential`（ref/type/username/secret）       | `Principal`（由 `CredentialVault.resolve` 构造） | `Principal.id = credential.ref`                              |
| `AuthState`（scheme/value/tokenRef/expiresAt） | 冻结的 `SecurityContext` 快照                    | `SecurityContext.refreshable=false`，`carrier` 同 `AuthScheme` |
| `AuthStrategy.login/renew/carrier`           | `SingleStepAuthFlow` 适配器                    | `challenge()` 返回空，`verify()` 调 `login()`                     |
| `AuthContext.state/renew/carry`              | `SecurityContext` + `AuthFlow.refresh`      | 续期仍走原 `AuthStrategy.renew`                                   |
| `CapabilityInvocation.data`                  | `Result.preview`                            | `Result.kind=SYNC` 且 `dataRef=null`                          |
| `CapabilityStatement.invoke(cap, params)`    | `Capability.execute(Descriptor, args)`      | 描述符由 `manifest.capabilityHint` + 参数推断                        |
| `?auth=xxx` URL 参数                           | `AuthFlowSelector` 解析                       | `xxx` 先查 v1 策略表，再查 v2 flow 表                                 |
| `401 重试一次 / 403 直败`                          | 骨架拒绝分类策略                                    | v1 预设：`retryOn=401`、`forbiddenOn=403`                        |

### 2.3 v1 调用在 v2 内核上的完整流程

以老代码 `sessionBuilder.connect(url).statement().invoke("fetchPage", params)` 为例，六步全部复用现有骨架：

```
1. 入口不变
   MucpSessionBuilder.connect(url, props)           ← 老签名
     → AbstractConnectionBuilder.build(facts)        ← 七阶段骨架原样执行
       PARSE → RESOLVE → PROBE → SETTLE → VERIFY → LOAD → CONNECT

2. 端点解析仍走唯一事实层
   EndpointSpec → EndpointFacts → ProbeVerdict → EndpointFacts.merge(settle)
   v2 不新增第二套端点模型；Redis/Kafka/FS 只追加 ConnectorModule 声明。

3. 身份映射
   CredentialVault.resolve(url) → Credential → PrincipalAdapter → Principal
   AuthFlowSelector.select(url)  → 若 url.auth 命中 v1 策略表 → SingleStepAuthFlow

4. 授权（v1 预设 = 单步流）
   AuthFlow.prepare(url, principal)      → PreparedAuth{input=credential, challenge=null}
   AuthFlow.verify(prepared, answer=null)→ SecurityContext（内部调用 AuthStrategy.login）
   SecurityContext 冻结 → 适配回 AuthState，注入 AuthContext（复用现有类）

5. 资源映射（v1 预设 = 独占单连接）
   ResourcePool.acquire(endpoint, profile, principal, mode=EXCLUSIVE, maxSize=1)
     → Lease(nativeHandle=openNative 的句柄, authContext)
     → 适配回 MucpConnection（复用现有接口）

6. 能力调用（v1 预设 = 同步预览）
   statement().invoke(cap, params) → Capability.execute → Result(kind=SYNC)
     → ResultAdapter → CapabilityInvocation（data=preview，dataRef 不暴露）
     → 401/403 分类、审计回填、sessionId 回填全部沿用 AbstractConnector.record
```

**关键点**：第 1、2、6 步的代码路径与 v1 完全相同；只有第 3–5 步在内核层多了一次映射，  
而这次映射的结果被适配回 v1 类型，所以调用方观察不到差异。

### 2.4 适配层三类组件（草案签名）

```java
/** v1 AuthStrategy → v2 AuthFlow。零挑战，一次 verify 完成。 */
public final class SingleStepAuthFlow implements AuthFlow {
    private final AuthStrategy legacy;
    public String id() { return legacy.id(); }
    public PreparedAuth prepare(MucpUrl url, Principal principal) {
        return PreparedAuth.of(url, principal, legacy.carrier()); // challenge 恒为 null
    }
    public AuthOutcome verify(PreparedAuth prepared, AuthAnswer answer) throws MucpException {
        Credential c = principal.credential();
        AuthState state = legacy.login(prepared.url(), c);
        return AuthOutcome.authenticated(SecurityContext.frozen(state, legacy.carrier()));
    }
    public SecurityContext refresh(SecurityContext expired) throws MucpException {
        return AuthOutcome.authenticated(
                SecurityContext.frozen(legacy.renew(expired.url(), expired.principal().credential(), expired.state()),
                        legacy.carrier())).context();
    }
}

/** v2 SecurityContext → v1 AuthState（供老连接器/老 API 消费）。 */
public final class SecurityContextAdapter {
    public static AuthState toState(SecurityContext ctx) { ... }   // 冻结快照
    public static AuthContext toContext(SecurityContext ctx) { ... } // 接回 stateSource / stateSink
}

/** v1 Lease → v1 MucpConnection（复用现有接口，不新造连接类型）。 */
public final class LeaseConnectionAdapter {
    public static MucpConnection wrap(Lease lease, Connector capability, RuntimeOptions runtime) { ... }
}
```

### 2.5 兼容边界：什么必须逐字一致

| 项         | v1 行为（必须保持）                                                  |
| --------- | ------------------------------------------------------------ |
| 连接数       | 一端点一身份恰好一条句柄；不因 v2 池化而多建                                     |
| 授权模式      | Web = LOGIN，DB/SSH/Mail = EMBEDDED，`authMode` 声明不变           |
| 401 / 403 | 401 续期重试一次，二次仍 401 → `MUCP_AUTH_FAILED`；403 直接失败不续期          |
| mock      | mock 由策略装饰实现，`AbstractDriver.authenticate` 仍 final           |
| sessionId | 连接只存 `sessionId()` 字符串，不持有 Session 对象（DAG）                   |
| 错误码       | `MucpErrorCode` 现有枚举不改，v2 只追加新码                              |
| 日志        | `Credential.describe()` / `AuthState.describe()` 不输出明文，v2 沿用 |

---

## 3. v2 四层模型

把"身份、会话、资源、能力"拆开后，每一层只有一个职责，且可被独立替换。

### 3.1 Principal（身份层）

身份是"谁在访问"，与端点、连接无关。一个 Principal 可跨多个端点、多条 Lease 复用。

```java
public interface Principal {
    String id();                       // 稳定标识，来自 credential.ref
    String displayName();
    Credential credential();           // 引用式；明文只在内存中
    Set<String> groups();              // 用于 Capability 授权（可选）
    Map<String, String> attributes();  // claims / 部门 / 租户等
}
```

`CredentialVault.resolve(ref)` 是 Principal 的唯一来源；明文密码 / token 不进 URL、不进日志、不进 `Result`。

### 3.2 SecurityContext（安全上下文）

授权态是**活对象**：它可被多条连接共享，刷新一次全部可见。

```java
public interface SecurityContext {
    Principal principal();
    AuthState state();                 // 当前授权态（实时读源，复用 v1 AuthState）
    AuthCarrier carrier();             // 值放哪里（复用 v1 AuthCarrier）
    boolean refreshable();             // 冻结快照 = false（v1 兼容）
    boolean expiring(long nowMillis);  // 提前续期窗口（复用 RENEW_AHEAD_MS）
    MucpUrl url();                     // 续期所需 URL
    String contextRef();               // tokenref:// 定位符，不含原文
    SecurityContext refresh() throws MucpException;  // 调 AuthFlow.refresh，回填 stateSink
    static SecurityContext frozen(AuthState state, AuthCarrier carrier) { ... }
}
```

与 v1 的关系：`AuthContext`（持有 `stateSource/stateSink/strategy/url/credential`）是 `SecurityContext` 在单连接场景下的  
具体实现；v2 把它提升为可跨连接共享的接口，`refresh()` 就是现在的 `AuthContext.renew()`。

### 3.3 Session（会话层）

会话不再是"一条连接"，而是"一个 Principal 在一次业务上下文里持有的一组租约 + 一份策略"。

```java
public interface MucpSessionV2 {
    String sessionId();
    Principal principal();
    SessionPolicy policy();                       // 超时 / 并发上限 / 允许的能力 / 审计级别
    Collection<Lease> leases();
    Lease lease(String endpointKey);              // 按端点取（没有则 acquire）
    CapabilityResult invoke(String capability, Map<String, String> args) throws MucpException;
    void close();                                 // 归还全部 Lease
}
```

v1 兼容：`SessionPolicy.maxLeases=1`、`SessionPolicy.sharing=NONE` 时，语义退化为一条连接一个会话。

### 3.4 ResourcePool + Lease（资源层）

资源层解决"连接数量"限制：句柄由池管理，按 key 复用，借出用租约，用完归还。

```java
public interface Lease extends AutoCloseable {
    String leaseId();
    Object nativeHandle();                        // JDBC Connection / JSch Session / Store / 客户端
    SecurityContext auth();
    boolean valid();                              // 健康检查
    void close();                                 // 归还池，不是销毁（幂等）
}

public interface ResourcePool {
    String key();                                 // endpoint + profile + principal 的复合键
    Lease acquire(AcquireMode mode, long timeoutMs) throws MucpException; // EXCLUSIVE / SHARED
    void release(Lease lease);
    int activeCount();
    int maxSize();
    void closeAll();                              // 优雅：先拒绝新借出，等在途归还
}
```


### 3.5 Capability + Result + DataRef（能力层）

能力升级为带契约的对象；结果区分同步 / 流式 / 异步，大对象走引用。

```java
public interface CapabilityDescriptor {
    String name();
    String version();                             // 对齐 MCP 协议版本
    Map<String, String> parameterSchema();        // 参数名 → 类型/约束
    ResultKind kind();                            // SYNC / STREAM / ASYNC
    boolean highRisk();
}

public interface Capability {
    CapabilityDescriptor descriptor();
    CapabilityResult execute(Lease lease, Map<String, String> args) throws MucpException;
}

public interface CapabilityResult {
    boolean success();
    Map<String, String> preview();                // 摘要，进审计与模型上下文
    DataRef dataRef();                            // 大结果引用；可为 null
    String cursor();                              // 流式游标；可为 null
    String error();
    long elapsedMs();
}
```

### 3.6 对象图与生命周期总表

| 对象 | 粒度 | 持有 | 不持有 | 生命周期 |
|---|---|---|---|---|
| `Principal` | 身份（可跨端点） | credential 引用、claims | 连接、Session | 由凭证源管理 |
| `SecurityContext` | 一次授权（可跨连接） | AuthState、carrier、刷新出口 | 原生句柄 | 随最早 Lease 创建，全部关闭后失效 |
| `Session` | 一次业务上下文 | Principal、policy、多个 Lease | 注册表 | 由 `SessionManager` 托管、TTL 回收 |
| `Lease` | 一个句柄借用 | nativeHandle、auth | Session | acquire → release，可复用 |
| `CapabilityResult` | 一次调用 | preview、dataRef、cursor | 原生句柄 | 调用返回即产生 |

**对象图是 DAG**：Session → Lease → (nativeHandle, SecurityContext)；SecurityContext → Principal。
没有任何对象持有 Session 的反向引用（延续 v1 的 `sessionId()` 解耦决定）。

---

## 4. AuthFlow：把"一次 login"升级为协议状态机

### 4.1 为什么 `login()` 表达力不够

`login(url, credential)` 是"输入两份数据、同步返回一份数据"。而真实认证协议是**带挂起的多轮交互**：

- 请求 A：`prepare` 生成一次性参数、返回挑战（跳转 URL / 验证码图片引用）；
- 用户离开框架，在浏览器 / 手机 / IdP 上完成某件事；
- 请求 B：`resume/verify` 携带答案回到框架，才产出授权态。

这中间必须有一个跨请求存活、防重放、带 TTL 的对象——这就是 `AuthAttempt`。

### 4.2 AuthFlow 接口完整签名

```java
public interface AuthFlow {
    String id();                                   // 对应 URL 的 ?auth= 值

    /** 阶段 1：准备。生成 state/nonce/PKCE，决定是否需要挑战。不发外部请求。 */
    PreparedAuth prepare(MucpUrl url, Principal principal, FlowOptions options)
            throws MucpException;

    /** 阶段 2：产出挑战。无挑战时返回 null（v1 等价路径）。 */
    AuthChallenge challenge(PreparedAuth prepared) throws MucpException;

    /** 阶段 3：校验应答。answer 来自 resume 请求；成功后产出 SecurityContext。 */
    AuthOutcome verify(AuthAttempt attempt, AuthAnswer answer) throws MucpException;

    /** 阶段 4：续期。默认用 refresh_token 或重放 prepare。 */
    SecurityContext refresh(SecurityContext expired) throws MucpException;

    /** 阶段 5：撤销（登出）。默认 no-op，OIDC/SAML 需实现。 */
    default void revoke(SecurityContext context) { }

    /** 挑战是否可恢复（多轮）。v1 单步流返回 false。 */
    default boolean resumable() { return false; }
}
```

五个阶段不是每个 flow 都必须做事：v1 单步流只实现 `prepare`（空）+ `verify`（调 login）；
OIDC 五个阶段全实现；验证码只做 `prepare → challenge → verify` 的循环。

### 4.3 核心数据模型

```java
/** prepare 的产物：一次认证的初始输入，尚未跨请求。 */
public final class PreparedAuth {
    String attemptId;          // 全局唯一
    MucpUrl url;
    Principal principal;
    AuthCarrier carrier;
    String state;              // 一次性 CSRF 参数（CIDR/SSO 必需）
    String nonce;              // OIDC 防重放
    String codeVerifier;       // PKCE verifier
    String codeChallenge;      // PKCE challenge = base64url(SHA256(verifier))
    long createdAt;
    long expiresAt;
}

/** 跨请求存活的挂起态；存进 AuthAttemptStore，一次性消费。 */
public final class AuthAttempt {
    String attemptId;
    String state;
    AuthChallenge lastChallenge;
    int attemptCount;          // 已尝试次数，超限作废
    int maxAttempts = 3;
    String phase;              // AWAITING_CALLBACK / AWAITING_ANSWER / DONE / FAILED
    String endpointKey;
    long expiresAt;            // 建议 5min（SSO）/ 120s（验证码）
}

/** 返回给调用方的挑战——只含"要用户做什么"，不含密钥。 */
public final class AuthChallenge {
    ChallengeType type;        // REDIRECT / IMAGE_CAPTCHA / OTP / MFA / WEB_AUTHN / CLIENT_CERT
    String instruction;        // 给用户看的提示
    String targetUrl;          // REDIRECT 用（含 state + codeChallenge）
    DataRef mediaRef;          // 图形/滑块验证码的图片引用；不内嵌 base64
    String attemptId;
    long expiresAt;
}

/** resume 请求携带的应答。 */
public final class AuthAnswer {
    String attemptId;
    String state;              // 回调场景必须有，与 attempt 比对
    String code;               // OIDC authorization code / 验证码答案 / OTP
    String factor;             // MFA 的第二因子类型
    Map<String, String> extras;
}

/** verify 结果：成功、需要下一轮挑战、或失败。 */
public final class AuthOutcome {
    enum Kind { AUTHENTICATED, CHALLENGE_AGAIN, FAILED }
    Kind kind();
    SecurityContext context();       // AUTHENTICATED 时非 null
    AuthChallenge nextChallenge();   // CHALLENGE_AGAIN 时非 null（换新 attemptId）
    String errorCode();
}
```

### 4.4 AuthAttemptStore 与 SecurityContextStore

认证中间态绝不能放在连接对象或 JVM 静态变量里，否则多实例部署时回调打到另一台机器就找不到 attempt。

```java
public interface AuthAttemptStore {
    void save(AuthAttempt attempt) throws MucpException;
    AuthAttempt take(String attemptId) throws MucpException;   // 原子取出并标记消费（防重放）
    void consumeState(String state) throws MucpException;      // state 一次性
    void remove(String attemptId);
}

public interface SecurityContextStore {
    void save(String contextRef, SecurityContext context, long ttlMs);
    SecurityContext load(String contextRef);
    void invalidate(String contextRef);
}
```

| 实现 | 适用 | 说明 |
|---|---|---|
| `InMemoryAuthAttemptStore` | 单实例 / 测试 / 本地 demo | ConcurrentHashMap + TTL 清理线程 |
| `RedisAuthAttemptStore` | 生产多实例 | `SET attemptId value NX EX ttl`，`GETDEL` 原子消费；state 用独立 key 防重放 |

**部署前提**：多实例 + SSO/验证码 ⇒ 必须提供 Redis（或其它共享 KV）；否则回调会因请求不亲和而失败。
这是 v2 引入 Redis 的真正理由，不是"再加一个 Redis 连接器"。

### 4.5 状态机与转换表

```
                 prepare
                    │
                    ▼
            ┌───────────────┐
            │  PREPARED     │
            └───────┬───────┘
                    │ challenge(type)
                    ▼
            ┌───────────────┐
            │ AWAITING_*    │◄──────────┐
            └───────┬───────┘           │ CHALLENGE_AGAIN
                    │ resume(answer)    │ 换新 attemptId
                    ▼                   │
              verify 判定 ───────────────┘
                │         │
         AUTHENTICATED   FAILED / 超限
                │
                ▼
        SecurityContext → 建 Lease
```

| 当前态 | 事件 | 条件 | 下一态 | 动作 |
|---|---|---|---|---|
| PREPARED | challenge=null | 单步流 | DONE | 直接 verify |
| PREPARED | challenge!=null | 需用户参与 | AWAITING_* | 存 attempt，返回挑战 |
| AWAITING_* | resume | state 匹配、未超时、次数未超限 | verify | 原子消费 attempt |
| AWAITING_* | resume | state 不匹配 / 超时 / 超限 | FAILED | 作废，返回 `MUCP_AUTH_FAILED` |
| verify | 成功 | — | DONE | 产出 SecurityContext |
| verify | 答案错误 | 次数未超限 | AWAITING_* | 换新 attemptId + 新 state |
| DONE | 401 | refreshable | DONE | refresh 回填，重试一次 |
| DONE | revoke | — | FAILED | 清 SecurityContext |

### 4.6 SingleStepAuthFlow：v1 兼容实现

v1 的 `AuthStrategy` 包装成 v2 flow 后，`challenge()` 恒为 `null`，`verify()` 直接调 `login()`；
没有 attempt 落库、没有跨请求、没有状态机开销。这就是第 2 章"v1 是 v2 特例"的具体落点。

---

## 5. 多种认证完整流程拆解

以下每个流程都给出：适用场景、逐步时序、接口调用、attempt 字段、失败处理、与 v1 的关系。
时序中的"框架"指 MUCP 内核；"调用方"指上层 Adapter / 控制器 / 页面。

### 5.1 表单登录（LIVE，v1 等价）

**场景**：用户名密码提交到站点登录表单，服务端返回会话 Cookie。这是 v1 `form-cookie` 的真实路径。

```
1. 调用方 → 框架：connect(url, credential)
2. 框架：AuthFlowSelector.select → SingleStepAuthFlow（url.auth=form-cookie）
3. prepare：读 url 与 principal，challenge=null
4. verify：legacy.login(url, credential)
     4a. AbstractAuthStrategy.submit → 真实 HTTP POST 到登录地址
     4b. 解析 Set-Cookie → AuthState(scheme=COOKIE, value=cookie串, tokenRef, expiresAt)
5. SecurityContext.frozen(state, carrier)
6. AbstractDriver.adopt：Cookie 收进 WebSession，接上 stateSource/stateSink（复用 v1）
7. 建 Lease → MucpConnection；后续请求由 AuthCarrier 写 Cookie 头
8. 401 → SecurityContext.refresh → strategy.renew（重登）→ 重建请求重试一次；403 直接失败
```

**attempt**：单步流不落 attempt。**失败**：登录页返回失败标记 → `MUCP_AUTH_FAILED`，不发半认证连接。
**与 v1 的关系**：完全等价，走的就是现有 `AbstractAuthStrategy` + `BuiltinWebDriver.adopt`。

### 5.2 Basic / Bearer / API Key（无挑战）

**场景**：凭证随每个请求携带，没有登录往返（内部 API、网关、开放平台）。

```
1. 调用方 → 框架：connect(url, credential)
2. prepare：challenge=null
3. verify：credential.secret → AuthState(scheme=BASIC|BEARER|API_KEY, value=...)
     - BASIC：base64(user:pass)，前缀由 SchemeCarrier 补
     - BEARER：token 原文
     - API_KEY：默认头 X-Api-Key，可用 withHeader 改
4. SecurityContext.frozen + 建 Lease
5. 每次 invoke：carryAuth 写头 → execute
6. 401 → refresh：token 过期则重取；无 refresh_token 则重放 login 一次；二次 401 → MUCP_AUTH_FAILED
```

**与 v1 的关系**：等价现有 `BasicStrategy` / `TokenExchangeStrategy` / `ApiKeyStrategy`。


### 5.3 OIDC 授权码 + PKCE（SSO）— 完整流程

**场景**：企业 SSO（Keycloak / Okta / Azure AD / 钉钉 / 企业微信 OAuth）。请求 A 跳转，请求 B 回调。

```
【请求 A：发起登录】
1. 调用方 → 框架：authFlow.prepare(url, principal, FlowOptions{redirectUri, scopes})
2. prepare：
     2a. 生成 state = random(32)、nonce = random(32)
     2b. 生成 codeVerifier = random(43~128)，codeChallenge = base64url(SHA256(verifier))
     2c. 组装 PreparedAuth，写入 AuthAttemptStore（phase=AWAITING_CALLBACK, ttl=5min）
3. challenge：返回 AuthChallenge{
       type=REDIRECT,
       targetUrl = authorizationEndpoint
                   ?response_type=code&client_id=...&redirect_uri=...
                   &scope=...&state=<state>&nonce=<nonce>
                   &code_challenge=<challenge>&code_challenge_method=S256,
       attemptId
     }
4. 框架 → 调用方：302 或 JSON challenge；请求 A 结束（无线程阻塞）

【用户离开框架】
5. 浏览器跳到 IdP；用户在 IdP 登录（MFA 也在 IdP 侧完成，MUCP 不介入）

【请求 B：回调】
6. IdP → 框架：GET redirect_uri?code=<code>&state=<state>
7. 框架：AuthAttemptStore.take(attemptId) 原子消费；比对 state
     7a. state 不匹配 / attempt 不存在 / 已超时 → MUCP_AUTH_FAILED（防 CSRF / 重放）
8. verify(attempt, answer{code, state})：
     8a. 后台 POST tokenEndpoint：
         grant_type=authorization_code&code=<code>&redirect_uri=...
         &client_id=...&code_verifier=<verifier>[&client_secret=...]
     8b. 校验 ID Token：签名、iss、aud、exp、nonce（与 attempt.nonce 比对）
     8c. 提取 access_token / refresh_token / scopes / claims
9. 产出 SecurityContext（refreshable=true），attempt.phase=DONE
10. 调用方用 context 建 Lease → 执行能力

【后续】
11. access_token 过期或 401：AuthFlow.refresh → tokenEndpoint(grant_type=refresh_token) → 回填
12. 登出：AuthFlow.revoke → end_session_endpoint + 清 SecurityContext
```

**attempt 字段**：attemptId / state / nonce / codeVerifier / codeChallenge / phase=AWAITING_CALLBACK / ttl=5min / maxAttempts=1。
**失败处理**：state 不符 → 拒绝；code 交换失败 → `MUCP_AUTH_FAILED`；ID Token 校验失败 → 拒绝且不建连接。
**与 v1 的关系**：v1 无法表达，v2 新增 `OidcAuthFlow`；老 Web 连接器一行不改。

### 5.4 SAML 2.0 POST Binding（SSO）

**场景**：企业内网 SSO（AD FS / Shibboleth），身份响应以 POST form 回传。

```
1. prepare：生成 state（对应 InResponseTo）、AuthnRequest ID，存 attempt（ttl=5min）
2. challenge：type=REDIRECT，targetUrl = IdP SSO URL ?SAMLRequest=<base64 deflate>
3. 用户在 IdP 登录
4. IdP → 框架：POST assertion consumer service，表单字段 SAMLResponse + RelayState
5. verify：
     5a. 校验 RelayState == attempt.state（防 CSRF）
     5b. 校验 InResponseTo == AuthnRequest ID
     5c. 验签（IdP 证书）、校验 Audience / Conditions / NotOnOrAfter
     5d. 提取 NameID / Attributes → Principal / claims
6. 产出 SecurityContext（scheme=BEARER 或 COOKIE，视下游系统）；phase=DONE
7. 401/过期：SAML 通常无 refresh_token → 重新走一遍 login（新 AuthnRequest）
8. revoke：SLO endpoint（可选）
```

**与 OIDC 的差异**：没有 code/token 交换，断言在回调里一次性给出；`codeVerifier` 不用，改用 `InResponseTo` 关联。

### 5.5 OAuth2 设备码（IoT / CLI 无浏览器）

**场景**：命令行工具、电视、无浏览器设备；用户在手机/电脑确认。

```
1. prepare：POST deviceAuthorizationEndpoint（client_id + scope）→ device_code + user_code + verification_uri
2. challenge：type=REDIRECT 或 OTP，instruction="请在 <verification_uri> 输入 <user_code>"，存 attempt（ttl=10min）
3. 框架开始低频轮询 tokenEndpoint(grant_type=urn:ietf:params:oauth:grant-type:device_code)
     - authorization_pending → 继续轮询（退避）
     - slow_down → 加大间隔
     - access_denied → FAILED
     - expired_token → FAILED
4. 成功 → SecurityContext；失败 → 清 attempt
```

**注意**：轮询在框架内的调度器执行，**不在 invoke 请求线程里**；这是专家规约"长任务不进请求处理器"的落点。

### 5.6 验证码认证（图形 / 短信 / 邮件 OTP / 滑块）

**场景**：站点登录需要验证码；v1 完全无法表达（表单策略只提交一次）。

```
【阶段 1：提交凭证，触发验证码】
1. 调用方 → 框架：authFlow.prepare(url, principal)
2. prepare：存 attempt（phase=AWAITING_ANSWER, ttl=120s, maxAttempts=3）
     注意：只存 credentialRef，不重复存密码原文
3. verify(attempt, answer=null)：
     3a. 提交用户名/密码（复用 AbstractAuthStrategy.submit）
     3b. 站点返回"需要验证码"→ 判定为 CHALLENGE_AGAIN
     3c. 验证码图片存为 DataRef（mediaRef），不进日志、不进模型上下文
4. challenge：type=IMAGE_CAPTCHA | SMS_OTP | EMAIL_OTP | SLIDER
     instruction="请输入验证码"，mediaRef=<图>，attemptId=<新>
5. 返回调用方：展示图片 / 提示用户查收短信邮件

【阶段 2：用户提交答案】
6. 调用方 → 框架：resume(attemptId, answer{code})
7. 框架：AuthAttemptStore.take 原子消费；校验 ttl 与 attemptCount
8. verify：
     8a. 用 attempt 里的 Cookie / CSRF / 隐藏字段重放登录表单，附验证码答案
     8b. 成功 → SecurityContext，phase=DONE
     8c. 答案错误且未超限 → 换新 attemptId + 新隐藏字段，CHALLENGE_AGAIN
     8d. 超限 → MUCP_AUTH_FAILED，attempt 作废
9. 建 Lease → 执行能力
```

**attempt 字段**：attemptId / phase=AWAITING_ANSWER / lastChallenge(含 mediaRef) / attemptCount / ttl=120s / Cookie+CSRF 快照（密文存储）。
**安全要点**：验证码图片走 `DataRef` 不作为字符串内嵌；服务端存 attempt 时对 Cookie/CSRF 做加密；答案错误必须换新挑战 ID 防止拿旧图暴力试。
**与 v1 的关系**：新增 `CaptchaAuthFlow`，连接器零改动——框架把验证码藏在 flow 里，`carryAuth` 之后一切照旧。

### 5.7 MFA / TOTP 多步挑战

**场景**：密码通过后仍需第二因子（TOTP / 短信 / 推送确认）。

```
1. prepare → verify(密码) → 站点返回"需要第二因子"
2. challenge：type=MFA，instruction="请输入 6 位动态码"，factor=TOTP，attemptId=<新>
3. 用户输入 TOTP → resume(attemptId, answer{code, factor=TOTP})
4. verify：提交第二因子 → 成功产出 SecurityContext
5. 失败 → 换新 attemptId 重试，最多 3 次；超限 → MUCP_AUTH_FAILED
```

**多步扩展**：若站点要求第三因子（如生物），则 verify 再次返回 `CHALLENGE_AGAIN`，循环直到 `AUTHENTICATED`；
attempt 里维护 `factorChain` 记录已完成因子，防止跳过。

### 5.8 mTLS 客户端证书

**场景**：金融 / 政务内网，认证发生在 TLS 握手层。

```
1. prepare：从 Principal 取 PRIVATE_KEY 类型 Credential（证书 + 私钥引用）
2. challenge=null（无应用层往返）
3. verify：ResourcePool.acquire 时把证书注入原生客户端的 TLS 配置
     - JDBC：DataSource SSL 属性
     - HTTP：SSLContext + KeyManager
     - 握手成功即认证，securityContext.state = AuthState(scheme=NONE 或 CUSTOM, ...)
4. 401/握手失败 → MUCP_AUTH_FAILED（无续期，证书轮换由凭证源负责）
```

**与 v1 的关系**：属 EMBEDDED 模式，v1 已有 `authMode=EMBEDDED` 的位置，v2 只补证书注入钩子。

### 5.9 原生内认证（DB / SSH / Mail，EMBEDDED）

**场景**：认证在协议握手内完成，没有可填充的请求头。

```
1. prepare：challenge=null
2. verify：credential → AuthState(scheme=PASSWORD, value=null, tokenRef=passwordref://..., expiresAt=0)
3. SecurityContext.frozen，refreshable=false
4. openNative：
     - DB：DriverManager.getConnection(url, user, pass)
     - SSH：JSch session + authPassword / authPublicKey
     - Mail：Store.connect(host, user, authCode) / Transport.connect
5. adopt 不接请求头（carryAuth 空操作），只登记审计态
6. 无 401 概念；连接断开 → 重建 Lease
```

**与 v1 的关系**：完全等价现有三个驱动的 `authMode=EMBEDDED`，是 v1 已覆盖的域。

### 5.10 统一错误码与失败语义

v2 只**追加**错误码，不改 v1 现有码：

| 新码 | 触发 | 处理 |
|---|---|---|
| `MUCP_AUTH_CHALLENGE_REQUIRED` | verify 前缺少必要挑战应答 | 返回 challenge，等 resume |
| `MUCP_AUTH_ATTEMPT_EXPIRED` | attempt 超时 | 作废，重新 prepare |
| `MUCP_AUTH_ATTEMPT_REPLAY` | state 不符 / attempt 已消费 | 拒绝，记安全审计 |
| `MUCP_AUTH_ATTEMPT_LIMIT` | 挑战次数超限 | 作废，返回失败 |
| `MUCP_AUTH_TOKEN_INVALID` | ID Token / 断言校验失败 | 拒绝，不建连接 |
| `MUCP_AUTH_REFRESH_FAILED` | refresh 失败且无可用旧态 | 返回失败，清 context |

失败时**不产出半认证连接**：任何 `verify` 非 `AUTHENTICATED` 的结果都不会进入 `newConnection`。

---

## 5A. CAS 单点登录协议（专项设计）

> 本节回应一个高频真实诉求：给定 CAS Server 的地址/端口，框架自己用用户名密码走完
> `sso/login?service=…` → 动态表单 → `service?ticket=ST` → 校验 → `JSESSIONID` → 访问成功，
> **不依赖浏览器**。这是 v1 完全无法表达、而 v2 必须原生支持的一类协议。

### 5A.1 先分清两种角色（决定用哪条流程）

CAS 里有两种视角，设计上必须分开，否则会互相污染：

| 角色 | 谁输入密码 | ticket 流向 | MUCP 做什么 | 对应模式 |
|---|---|---|---|---|
| **A 网关/资源方** | 用户在浏览器登录 CAS | CAS → 浏览器 → MUCP 回调 | 接住回调、后台校验 ticket、建 SecurityContext | 与 §5.3 OIDC **同构**，被动等回调 |
| **B 自动化客户端** | 框架持有用户名密码 | 框架自己跟随 302 拿 ticket | 模拟浏览器走完整链路，拿到业务系统 `JSESSIONID` | 本节重点，主动握手 |

用户描述的"知道 IP 端口 → 解析每次不一样的表单 → 真实登录 → ticket → JSESSIONID → 页面成功"
是 **B 自动化客户端**。下面以 B 为主，A 只在 §5A.8 简述（复用 OIDC 回调骨架）。

### 5A.2 浏览器到底需不需要（结论先行）

**标准 CAS 不需要浏览器，纯 HTTP 请求即可完成。** 原因：CAS 登录页是服务端渲染，
动态字段（`execution` / `lt` / `_eventId` / CSRF）都在 HTML 源码里，用
`HttpURLConnection` 或任意 HTTP 客户端跟随 302、维护 CookieJar、解析 HTML 就能走通。

只有三种情况才引入外部能力，且都做成扩展点，不是默认路径：

| 登录页形态 | 纯 HTTP | 需要什么 | 落点 |
|---|---|---|---|
| 标准 CAS 表单（服务端渲染） | ✅ 能 | HTTP 客户端 + CookieJar + HTML 解析 | 默认主路径 |
| 带验证码（图形/短信/滑块） | ⚠️ 部分 | 人或打码服务补答案 | `challenge` 挂起 → `resume`（§5A.6） |
| JS 动态渲染 / SPA 登录页 | ❌ 不能 | 无头浏览器执行脚本 | `BrowserAdapter` 可选扩展（§5A.7） |
| 设备/浏览器指纹校验 | ❌ 不做 | 真实浏览器环境 | 框架**不内置**，尊重站点防护 |

**判断准则**：登录页 HTML 源码里能拿到下一次请求所需的全部字段 ⇒ 纯 HTTP；
字段要执行 JS 才出现 ⇒ 浏览器。设计默认站在"纯 HTTP"，浏览器是显式 opt-in。

### 5A.3 纯 HTTP 六步链路（自动化客户端模式）

```
1. GET  <cas>/cas/login?service=<callbackUrl>
       → 200 登录页 HTML + CAS 自己的 JSESSIONID/CASTGC（存进 CookieJar）
2. FormParser.parse(html)
       → 提取 form action、method、隐藏字段 execution/lt/_eventId/csrf、验证码标记
3. POST <form action>（携带上一步 CookieJar + 动态字段 + 用户名密码）
       → 不自动跟随 302，捕获 Location: <callbackUrl>?ticket=ST-xxx
       若返回登录页且带错误提示/验证码 ⇒ 判定 CHALLENGE_AGAIN（§5A.6）
4. 从 Location 提取 ticket（一次性），写进 AuthAttempt
5. TicketValidator.validate(ticket, callbackUrl)
       → GET <cas>/cas/serviceValidate?ticket=ST&service=... → XML authenticationSuccess
       解析出 principal 名 / attributes；失败返回 authenticationFailure + code
6. 产出 Principal → SecurityContext；业务系统的 JSESSIONID 由
   AuthCarrier 按 scheme 装入后续请求头；Lease 携带该上下文执行能力
```

**两个 Cookie 域不能混**：步骤 1–5 的 `JSESSIONID` 是 **CAS Server** 的（维持登录流程），
步骤 6 的 `JSESSIONID` 是 **业务系统** 的（最终访问凭证）。CookieJar 必须按域隔离存储，
否则会把 CAS 的会话 Cookie 错带到业务系统。这是实现时最常见的 bug。

### 5A.4 CasAuthFlow：套进 v2 五阶段状态机

`CasAuthFlow` 实现 §4.2 的 `AuthFlow`，五个阶段各司其职：

```java
public final class CasAuthFlow implements AuthFlow {
    private final FormParser formParser;          // 扩展点 1：动态字段解析
    private final TicketValidator ticketValidator;// 扩展点 2：ticket 校验
    private final CookieJar cookieJar;            // 扩展点 3：按域隔离的 Cookie 容器
    private final BrowserAdapter browser;         // 扩展点 4：可选，JS 渲染兜底
    private final AuthAttemptStore attempts;      // 复用 §4.4，多实例用 Redis

    @Override public String id() { return "cas"; }

    /** 阶段 1：准备。生成 attemptId/state，记录 callbackUrl 与 CAS 地址；不发外部请求。 */
    @Override public PreparedAuth prepare(MucpUrl url, Principal p, FlowOptions opt) {
        String state = random(32);
        PreparedAuth pa = PreparedAuth.of(url, p, /* carrier */ null);
        pa.state = state;
        pa.endpointKey = opt.get("casServerUrl") + "|" + url.getHost();
        attempts.save(AuthAttempt.cas(pa.attemptId, state, pa.endpointKey, ttlMs()));
        return pa;
    }

    /** 阶段 2：挑战。CAS 自动化模式默认 null——密码由 Principal 提供，无需用户参与。
     *  仅当登录页出现验证码时，由 verify 返回 CHALLENGE_AGAIN（见 §5A.6）。 */
    @Override public AuthChallenge challenge(PreparedAuth pa) { return null; }

    /** 阶段 3：执行 §5A.3 六步握手，产出 SecurityContext 或下一轮挑战。 */
    @Override public AuthOutcome verify(AuthAttempt attempt, AuthAnswer answer) {
        // GET 登录页 → parse → POST → 捕获 ticket → serviceValidate → Principal
    }

    @Override public SecurityContext refresh(SecurityContext expired) {
        // CAS 的 CASTGC/TGT 有独立续期端点；无 TGT 时重放 prepare→verify（需重新持密码）
    }

    @Override public boolean resumable() { return true; } // 验证码/MFA 时可挂起恢复
}
```

`verify` 内部把六步拆成可测试的私有方法（`fetchLoginPage` / `extractTicket` /
`validateTicket`），单测可分别注入假 HTML、假 302、假 XML，无需真实 CAS Server。

### 5A.5 扩展点清单（"设置支持扩展"的落点）

| 扩展点 | 职责 | 默认实现 | 何时替换 |
|---|---|---|---|
| `FormParser` | 从登录页 HTML 提取 form action / 隐藏字段 / 验证码标记 | `RegexFormParser`（JDK 正则，零依赖）；可选 `JsoupFormParser` | 站点字段命名特殊、非标准结构 |
| `TicketValidator` | 校验 ST，解析 XML 身份 | `Cas20ServiceValidate`（兼容 CAS 2.0/3.0 `/serviceValidate`） | CAS 1.0 `/validate`、REST 协议、自定义 attributes |
| `CookieJar` | 按域存 Cookie，提供请求时回填 | `InMemoryCookieJar`（内存，单实例） | 多实例用 `RedisCookieJar`；敏感环境用加密持久化 |
| `BrowserAdapter` | 执行 JS 渲染登录页，输出最终 HTML/字段 | **默认空**（不引入浏览器依赖） | SPA 登录页 / 滑块验证码 |
| `AuthAttemptStore` | 挂起态持久化（已有 §4.4） | `InMemoryAuthAttemptStore` | 多实例生产用 Redis |
| `CaptchaResolver` | 验证码答案来源（人 / 打码服务） | 人工（走 `resume`） | 接入第三方打码服务 |

注册沿用现有优先级：**内置 < SPI < 配置 < `register()`**。新增 CAS 域只需实现
`ConnectorModule` 的四槽位（resource driver / auth flow / capability registry / probe enricher），
核心代码不改一行（§7 扩展模型）。

### 5A.6 验证码 / MFA 的挂起恢复（CAS 的特点）

CAS 的验证码不是独立端点，而是**登录页的一次失败响应**——同一套 `verify` 循环即可处理：

```
verify 第 3 步 POST 后：
  ├─ 302 + ticket        → 正常，进入第 4/5 步
  ├─ 200 登录页 + 验证码标记 → 抽取图片为 DataRef，返回 AuthOutcome.CHALLENGE_AGAIN
  │     challenge.type = IMAGE_CAPTCHA | SMS_OTP | SLIDER
  │     换新 attemptId，attempt 存：CookieJar 快照 + 动态字段 + credentialRef（不存密码原文）
  └─ 200 登录页 + "用户名密码错误" → FAILED，attemptCount++，超限作废
用户补答 → resume(attemptId, answer{code}) → verify 用 attempt 里的 Cookie/字段重放 + 答案
```

要点与 §5.6 完全一致：**答案错误必须换新 attemptId 与新动态字段**，防止拿旧验证码暴力重试；
验证码图片走 `DataRef`，不进日志、不进模型上下文。

### 5A.7 BrowserAdapter：可选的浏览器兜底

只在登录页字段由 JS 生成时启用，接口刻意做窄——只暴露"取最终表单字段"，不暴露完整浏览器控制：

```java
public interface BrowserAdapter {
    /** 在给定 attempt 上下文中打开登录页，执行必要脚本，返回可直接 POST 的表单字段。 */
    LoginFields render(String loginUrl, Map<String, String> hiddenSeed) throws MucpException;
    /** 滑块/点击类验证码：返回操作后的 Cookie，不模拟真人行为细节。 */
    String solveInteractive(String challengeRef) throws MucpException;
}
```

默认 `NoOpBrowserAdapter` 抛 `MUCP_AUTH_BROWSER_REQUIRED`，提示改用纯 HTTP 或人工介入。
生产接 Selenium/Playwright 由使用方提供实现（不作为框架依赖，避免把浏览器拖进核心包）。

### 5A.8 网关/资源方模式（角色 A，简述）

MUCP 作为被 CAS 保护的业务系统时，走 §5.3 OIDC 回调骨架的同构版本：
`prepare` 生成 `service` 回调 URL 并写 attempt → `challenge` 返回 REDIRECT 到 CAS →
浏览器带 `?ticket=` 回 `/mucp/auth/callback` → `AuthAttemptStore.take` 原子消费比对 state →
`verify` 后台 `serviceValidate` → 建 SecurityContext。与 OIDC 的差别仅在"用 ticket 换身份"
替代"用 code 换 token"，不重复展开。

### 5A.9 与 v1 的关系：现在就能落地的捷径

v1 的 `AuthStrategy.login` 是一次 `submit`，**原生无法表达多轮握手**。但关键事实是：
`AbstractAuthStrategy.submit(LoginForm)` 是 `protected` 钩子，可以覆写成"一次调用内做多轮 HTTP"。
因此 CAS 自动化登录**不必等 v2 内核**，今天用 v1 扩展点即可落地：

```java
public class CasAutomatedStrategy extends AbstractAuthStrategy {
    @Override public String id() { return "cas-automated"; }

    @Override protected LoginForm preLogin(MucpUrl url, Credential credential) {
        // 只产出"登录页地址 + 凭证"，真正的多轮在 submit 内完成
        return LoginForm.form(casLoginUrl(url), null, headers());
    }

    @Override protected LoginResponse submit(LoginForm form) throws MucpException {
        // 覆写点：GET 登录页(带 CookieJar) → FormParser 解析动态字段
        //         → POST → 捕获 302 ticket → serviceValidate → 带上业务 JSESSIONID 的响应
        // 返回最终 LoginResponse，其 cookies 含业务系统 JSESSIONID
    }
    // postLogin 沿用默认 joinCookies：从最终响应提取业务 JSESSIONID
}
```

注册为 `?auth=cas-automated` 后，v1 的 `AbstractDriver` 四步骨架与连接器七步骨架
**一行不改**就获得 CAS 自动化能力——这正是 v1 扩展点设计的价值：
CAS 是"多轮握手"，但对外仍收敛成"一次 login 返回 AuthState"。

v2 的价值在于把这套流程显式化、可挂起（验证码/MFA）、可池化（TGT 复用）、
可审计（attempt 全程留痕），而不仅是塞在一次 `submit` 里。

### 5A.10 错误码与配置

追加错误码（不改 v1 现有码）：

| 新码 | 触发 | 处理 |
|---|---|---|
| `MUCP_AUTH_CAS_TICKET_MISSING` | 302 无 ticket / 登录失败页 | 判定失败，不建连接 |
| `MUCP_AUTH_CAS_VALIDATE_FAILED` | serviceValidate 返回 authenticationFailure | 带 code 返回，记审计 |
| `MUCP_AUTH_CAS_FORM_PARSE_FAILED` | 登录页找不到 form/动态字段 | 提示换 FormParser 或启用 BrowserAdapter |
| `MUCP_AUTH_CAS_CAPTCHA_REQUIRED` | 登录页含验证码标记 | 返回 challenge，等 resume |
| `MUCP_AUTH_BROWSER_REQUIRED` | 字段需 JS 生成但无 BrowserAdapter | 明确提示 opt-in 浏览器 |

配置示例（沿用 §9 分层，运行时开关不进 URL）：

```yaml
mucp:
  auth:
    cas:
      server-url: https://sso.example.com/cas
      login-path: /login
      validate-path: /serviceValidate
      protocol: cas30            # cas10 | cas20 | cas30
      callback-url: https://mucp.example.com/mucp/auth/callback
      form-parser: regex         # regex | jsoup | <spi-id>
      cookie-scope: per-domain   # 强制按域隔离
      attempt-ttl-ms: 300000
      browser-adapter: none      # none | <spi-id>，默认不引入浏览器
      ticket-validator: default  # default | <spi-id>
```

### 5A.11 反例（明确不做）

| 不做 | 原因 |
|---|---|
| 把 CAS 登录页当普通表单，一次性 POST | 动态字段每次不同，必然失败 |
| 把 CAS 的 JSESSIONID 与业务系统 JSESSIONID 混在一个 CookieJar | 串会话，安全漏洞 |
| 默认引入无头浏览器 | 破坏"纯 HTTP 主路径"，增加部署与合规成本 |
| 模拟真人行为绕过设备指纹/滑块 | 尊重站点防护，不做反爬对抗 |
| 把 ticket 当长期凭证 | ticket 一次性，只用一次校验即弃 |
| 密码原文写进 attempt | 只存 credentialRef，敏感态加密 |

---

## 6. 资源池与租约

### 6.1 为什么需要池

v1 的连接数 = 端点 × 身份。v2 用 `(endpoint, transportProfile, principal)` 做 key 池化句柄，
连接数变成**可配置上限**，与身份数解耦；`AcquireMode.SHARED` 允许同一身份并发复用句柄（需协议线程安全，如 JDBC 连接池）。

### 6.2 key 设计

```
poolKey = hash(endpointKey, transportProfile, principal.id(), authContextRef)
```

- `endpointKey`：来自 `EndpointFacts` 的规范化端点（host:port + systemType）。
- `transportProfile`：如 `jdbc-mysql` / `http-keepalive` / `ssh-session` / `kafka-consumer-group`。
- `principal.id()`：不同身份不共享。
- `authContextRef`：授权态不同的上下文不共享（避免串 token）。

### 6.3 健康检查与驱逐

- 借出前 `Lease.valid()`（轻量探针：JDBC `isValid` / HTTP 连接状态 / JSch `isConnected`）；
- 归还时若发现失效 → 丢弃并计数；
- 空闲超过 `pool.idleEvictMs` → 驱逐；达到 `maxSize` 时按 LRU 淘汰空闲租约；
- 健康检查结果进 Observability 端口（不进 `CapabilityResult`）。

### 6.4 closeAll 与在途调用

优雅关闭三步：
1. 标记池为 `DRAINING`，拒绝新 `acquire`；
2. 等待在途 `Lease` 归还（带 `drainTimeoutMs`）；
3. 超时后强制关闭剩余句柄，记录未归还租约 ID。

v1 兼容模式下 `maxSize=1`，`closeAll` 行为与当前 `DefaultMucpSessionManager.closeAll` 一致。

---

## 7. 能力契约与 DataRef

### 7.1 CapabilityDescriptor

能力名带命名空间与版本，Adapter 负责映射，不再靠字符串裸匹配：

```json
{ "name": "mcp.tools.call", "version": "2025-06-18", "kind": "SYNC",
  "params": { "url": "string", "method": "string" }, "highRisk": false }
```

老 manifest 的字符串数组 `capabilityHint` 继续生效；新格式是可选增强，两者并存（兼容边界）。

### 7.2 Result 三种形态

| kind | 语义 | 结果承载 | 典型域 |
|---|---|---|---|
| `SYNC` | 一次调用一次返回 | `preview` + 可选 `dataRef` | Web / DB query / Mail list |
| `STREAM` | 游标分批 | `cursor` + `DataRef` 分页 | Kafka consume / DB 大结果集 / 文件下载 |
| `ASYNC` | 提交后取 | `taskRef` + 轮询/回调 | Kafka produce ack / 文件转储 |

### 7.3 DataRef + DataFetcher

```java
public final class DataRef {
    String sessionId;
    String invocationId;
    String kind;        // rows / message / page / file / captcha-image
    String cursor;      // 分页游标
    long expiresAt;
}

public interface DataFetcher {
    DataPage fetch(DataRef ref, int offset, int limit) throws MucpException;
}
```

**边界**：`fetch` 是一次**独立、可审计**的能力调用，仍走连接器与原生句柄，
不把 MUCP 变成数据面代理。Adapter 凭 `DataRef` 分页拉完整结果；模型上下文只吃 `preview`。

**触发前提**：仅当 MCP Adapter 是**独立进程**且需要分页完整结果时才启用；同进程 Adapter 直接用 `preview/data` 即可。
验证码图片也复用 `DataRef(kind=captcha-image)`，避免 base64 进日志。

### 7.4 与 v1 CapabilityInvocation 的互转

```java
CapabilityInvocation v1 = CapabilityInvocation.ok(cap, result.preview());
// dataRef / cursor 不暴露给 v1 调用方，只在 v2 通道传递
```

老消费者看到的 `data` 与现在逐字一致；新消费者通过 v2 API 拿 `DataRef`。

---

## 8. 新域扩展示例

**统一原则**：新域不继承"登录→invoke"，只实现 `ConnectorModule` 的四个槽位：
资源驱动、`AuthFlow`、能力注册表、探测 / Facts 增强器。核心代码不改一行。

### 8.1 Redis

| 槽位 | 实现 |
|---|---|
| 资源 | `RedisResourcePool`：Jedis/ Lettuce 池；单节点 / cluster / sentinel profile |
| 认证 | `RedisAuthFlow`：ACL 用户密码 / TLS 证书，EMBEDDED 模式 |
| 能力 | `get/set/del/scan`（SYNC）、`pub/sub`（STREAM） |
| 探测 | PING / INFO banner |

### 8.2 Kafka

| 槽位 | 实现 |
|---|---|
| 资源 | `KafkaResourcePool`：AdminClient + Producer + ConsumerGroup，按 group 管 offset |
| 认证 | SASL PLAIN / SCRAM / GSSAPI / OAUTHBEARER |
| 能力 | `produce`（ASYNC ack）、`poll/subscribe`（STREAM）、`commit`（SYNC） |
| 探测 | bootstrap handshake |

### 8.3 文件系统（Local / SFTP / S3）

| 槽位 | 实现 |
|---|---|
| 资源 | `FsResourceProvider`：Local / SFTP / S3 / HDFS，虚拟根路径 |
| 认证 | 系统用户 / SSH 密钥 / IAM 角色 / 预签名 URL |
| 能力 | `list/read/write/copy/watch`；大文件走 `DataRef(kind=file)` 分块 |
| 探测 | 路径可列 / bucket 可达 |

### 8.4 四槽位落地清单（固定流程）

1. 定义 `CapabilityDescriptor`（含 schema / version / kind）；
2. 实现 `ResourcePool` 的 `acquire / health / release`；
3. 实现或复用 `AuthFlow`；
4. 注册 `ConnectorModule`（protocols / systemTypes / 默认 auth / capabilityHint）；
5. 跑统一契约测试（见第 13 章）；
6. 不碰 `AbstractConnectionBuilder` / `AbstractDriver` / `AbstractConnector` 的 final 骨架。

---

## 9. 配置与存储


### 9.1 配置分层（不进 URL）

延续 v1 的 `RuntimeOptions` 决定：URL 只表达"用户写了什么"，运行时开关走配置。

```yaml
mucp:
  runtime:
    mock: false                       # 默认 false；生产禁止静默假数据
    requestTimeoutMs: 10000
    sessionTtlMs: 1800000
  pools:
    maxSize: 20
    idleEvictMs: 300000
    acquireTimeoutMs: 5000
  auth:
    attemptStore: redis               # memory | redis
    attemptTtl:
      oidcMs: 300000
      captchaMs: 120000
    securityContextStore: redis
  oauth:
    clientId: ${MUCP_CLIENT_ID}       # 全部来自环境变量
    clientSecret: ${MUCP_CLIENT_SECRET}
    redirectUri: ${MUCP_REDIRECT_URI}
```

**专家规约落地**：所有密钥来自环境变量并启动时集中校验、快速失败；只提交占位 `.env.example`；
配置错误（如缺 `redirectUri`）在启动期报错，不留到运行期。

### 9.2 密钥管理

- `Credential.secret` / `clientSecret` 只在内存；`describe()` / `toString()` 永不输出；
- `AuthAttemptStore` 里的 Cookie / CSRF 快照加密存储；
- `DataRef` / `tokenRef` 是定位符，可审计、可序列化，但不含原文。

### 9.3 Observability 统一端口

延续 `extension-points.md` 的端口草案，v2 增加两个事件：

```java
void authChallengeIssued(AuthObserved ctx);   // flow/challengeType/attemptId/ttl
void leaseAcquired(LeaseObserved ctx);        // poolKey/mode/activeCount/maxSize/waitMs
```

metrics（建连 / 调用 / 续期 / 挑战计数与耗时）、tracing（`sessionId` 贯穿）、audit 三件套统一出口，
默认 `LoggingObservability`，行为与当前日志一致；不在 `AbstractConnector.record` 里直接 import 指标 SDK。

---

## 10. 执行流程总览

### 10.1 建会话

```
EndpointFacts → Principal
  → AuthFlow.prepare →（若有挑战）challenge → 用户参与 → resume → verify
  → SecurityContext → Session 绑定 Principal
  → ResourcePool.acquire → Lease
  → 适配回 MucpConnection / MucpSession（v1 API）
```

### 10.2 能力调用

```
Session.invoke(cap, args)
  → CapabilityDescriptor 校验（schema/version）
  → authExpiring ? refresh
  → request → carryAuth → execute
  → 403 直败 / 401 续期重试一次
  → Result（sync/stream/async）→ preview + dataRef
  → 审计回填（sessionId/connectorId/elapsedMs）
```

### 10.3 续期

```
401 或 expiring → SecurityContext.refresh()
  → AuthFlow.refresh（refresh_token / 重放 prepare）
  → stateSink 回填 → 所有共享该 context 的 Lease 立即可见
  → 重建 request → carryAuth → 重试一次
```

### 10.4 关闭

```
Session.close → 归还全部 Lease → ResourcePool.release
  → 无引用后 SecurityContext.invalidate
  → SessionManager 移除会话（v1 closeAll 语义不变）
```

---

## 11. 迁移计划（分阶段）

| 阶段 | 内容 | 兼容保证 | 验收 |
|---|---|---|---|
| P0 | 加内核接口（Principal / SecurityContext / AuthFlow / Lease / Capability），不改 v1 行为 | 老代码零改动 | 现有 83 测试全绿 |
| P1 | 加 `SingleStepAuthFlow` + 三个适配器；v1 API 委托内核 | v1 路径逐字等价 | 契约测试锁定连接数 / 401-403 / sessionId DAG |
| P2 | 实现 `InMemoryAuthAttemptStore` + 验证码 / MFA flow（单实例） | 新增能力，不影响老域 | 端到端挑战流程测试 |
| P3 | 实现 OIDC / SAML flow + `RedisAuthAttemptStore`（多实例） | 需 Redis 前提 | 本地 IdP（Keycloak）集成测试 |
| P4 | ResourcePool / Lease 池化（先 DB，再 HTTP） | 默认仍单连接 | 并发 / 上限 / closeAll 测试 |
| P5 | 新域（Redis / Kafka / FS）以 ConnectorModule 接入 | 核心代码不改 | 每域契约测试 + LIVE 场景 |
| P6 | CapabilityDescriptor 版本化 + DataRef（等 Adapter 部署形态明确） | 老 manifest 并存 | Adapter 联调 |

**回滚**：每阶段独立可回滚；P0–P1 只加不改，P2 起新能力都在新 flow / 新域里，出问题关闭注册即可。

---

## 12. 反例表：明确不做

| 不做 | 原因 |
|---|---|
| 把 Redis / Kafka 塞进"登录一次拿连接" | 会污染连接语义，池 / 流 / offset 无处安放 |
| 把 MFA / OAuth 跳转塞进 `AuthStrategy.login` | 会把函数变成不可测试的隐式状态机 / 阻塞线程 |
| 用 JVM 静态 Map 存 attempt / Cookie | 多实例串号，等价于已被修复的 `CookieHandler.setDefault` 问题 |
| 验证码图片 base64 内嵌进日志 / 模型上下文 | 泄露 + 上下文膨胀；走 `DataRef` |
| 把完整数据面结果塞进 `CapabilityInvocation` | 控制面 / 数据面边界失守；走 `preview + DataRef` |
| Adapter 直接拿 `nativeHandle()` 读 JDBC / JSch | 能力门面漏掉，失去审计与统一错误 |
| 在 final 骨架里写 `if (v2)` 分支 | 破坏"一条骨架"原则；差异用配置 + 适配注入 |
| 引入独立 `FactsDraft` 类型 | `EndpointFacts` + `sources` 已表达草稿/定稿两态，拆散三层模型 |
| 默认 `mock=true` | 安全敏感系统默认值不该静默返回假数据（v1 已改 false） |

---

## 13. 测试策略

### 13.1 分层

| 层 | 测什么 | 手段 |
|---|---|---|
| 单元 | flow 状态机、attempt 存储、映射适配 | mock vault / 假 store / 可控时钟 |
| 契约 | "新实现接进来流程顺序没变" | 锁定 final 骨架调用序列 |
| 集成 | OIDC / 验证码端到端 | 本地 Keycloak + 假验证码站点 |
| 并发 | closeAll vs 在途调用、池上限、attempt 原子消费 | 多线程夹具 + 故障注入 |

### 13.2 v1 兼容契约测试（必须全绿）

1. `v1PathKeepsExclusiveSingleConnection`：v1 配置下连接数恒为 1；
2. `v1AuthModeUnchanged`：Web=LOGIN、DB/SSH/Mail=EMBEDDED；
3. `v1RetrySemantics`：401 重试一次、403 不续期、二次 401 报 `MUCP_AUTH_FAILED`；
4. `v1ConnectionHoldsSessionIdOnly`：无 Session 反向引用（DAG）；
5. `v1InvocationDataUnchanged`：`data` 内容与 v1 逐字一致，无 `dataRef` 泄漏。

### 13.3 v2 新能力测试

- `oidcFlowResumesAcrossRequests`：prepare 与 verify 在不同线程 / 实例完成（用共享 store）；
- `oidcRejectsStateMismatch` / `oidcRejectsReplayedAttempt`：防 CSRF / 防重放；
- `captchaFlowRotatesAttemptIdOnWrongAnswer`：答案错误换新 ID；
- `captchaAttemptExpires` / `captchaAttemptLimit`：TTL 与次数上限；
- `mfaRequiresAllFactors`：未完成因子链不能到 AUTHENTICATED；
- `poolRespectsMaxSizeAndCloseAllDrains`：池上限与优雅关闭；
- `dataRefFetchIsAudited`：分页拉取是独立可审计调用。

### 13.4 故障注入

使用 test-scope 的 `MucpTestKit`：`FlakyIdP` / `FlakyAuthAttemptStore` / 可控时钟，
锁定：attempt 存储抖动、token 端点超时、closeAll 竞争、refresh 失败保留旧态。

---

## 14. 与现有文档的关系 & 术语表

| 文档 | 职责 |
|---|---|
| `docs/docs/architecture.md` | 权威现状架构：七阶段 + 两条骨架 + 认证主链路——系统现在怎么工作 |
| `docs/docs/architecture-flow.md` | 现状架构流程图（Mermaid）：分层、认证状态机、CAS、demo、测试 |
| `docs/docs/design-auth.md`（本文） | 认证设计：四层模型、身份/会话/资源/能力、多种认证完整流程、CAS |
| `docs/docs/design-model.md` | 配置与驱动模型（历史设计稿，保留参考价值） |
| `docs/docs/design-evolution.md` | 演进决策记录（驱动四步骨架、连接器七步模板） |
| `docs/docs/walkthrough.md` | 运行时全链路：配置 → 解析 → 驱动 → 连接 → 授权 → 能力 |
| `docs/docs/connector-interface.md` | Connector 契约（七步模板与钩子） |
| `docs/docs/extension-points.md` | 现有扩展点 + 后续路线（Observability / DataRef / 版本化） |
| `docs/docs/SPEC-MUCP.md` | 协议规范（消息格式） |

> **文档约定**：所有设计文档统一放在 `docs/docs/`，按职责命名，不靠版本代际或编号区分。
> 产品版本是 2.0.0；认证模型（`AuthFlow` / `SecurityContext` / CAS）已是**主架构**——
> 驱动建连、连接持有、连接器续期全部直接走认证流，不再有"v1 兼容层"或旁挂的 v2 包。

### 术语表

| 术语 | 含义 |
|---|---|
| `Principal` | 身份：谁在访问，跨端点 / 连接复用 |
| `SecurityContext` | 安全上下文：可共享、可刷新的授权态（v1 `AuthContext` 的提升） |
| `AuthFlow` | 认证协议状态机：prepare / challenge / verify / refresh / revoke |
| `AuthAttempt` | 跨请求挂起态：带 TTL、一次性消费、防重放 |
| `Lease` | 原生句柄的一次借用，用完归还池 |
| `ResourcePool` | 按 `(endpoint, profile, principal)` 池化句柄，提供上限与健康检查 |
| `CapabilityDescriptor` | 带 schema / version / kind 的能力契约 |
| `DataRef` | 数据面引用定位符；`fetch` 分页拉完整结果，MUCP 仍不代理数据面 |
| `SingleStepAuthFlow` | v1 `AuthStrategy` 的适配器：零挑战、一步 verify |

---

## 15. 评审待决项

以下内容需评审拍板后才能进入实现：

1. **ResourcePool 是否进 P0 还是 P4**：先做池能立刻解决连接数，但会动到 v1 的"一端点一连接"默认；建议按第 11 章放 P4。
2. **DataRef 的 Adapter 部署形态**：同进程还是独立进程？决定 P6 是否做、何时做。
3. **AuthAttemptStore 选型**：Redis 是否作为 v2 生产前提？影响 SSO / 验证码能否上多实例。
4. **能力名版本化策略**：全量加前缀（破坏性）还是新格式并存（推荐）？建议并存。
5. **SAML / 设备码的优先级**：若近期无客户诉求，可延后到 P4 之后。
