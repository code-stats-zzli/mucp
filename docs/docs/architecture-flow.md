# MUCP 2.0.0 完整架构与流程图

> 版本：2.0.0（认证状态机成为主架构的版本）
> 状态：认证模型已架构级落地——驱动建连、连接持有、连接器续期全部直接走 `AuthFlow`/`SecurityContext`，
> 无旁挂 v2 包、无 v1 兼容层。全量 95 个测试通过。
> 本文描述**系统现在怎么工作**，与 `design-auth.md`（认证设计）配套。

---

## 0. 版本与实现边界

| 层 | 状态 | 说明 |
|---|---|---|
| 编排内核（七阶段 + 两条 final 骨架） | ✅ 已实现 | 驱动四步、连接器七步、401/403 分流、sessionId DAG |
| 认证主架构（`com.omni.framework.mucp.auth`） | ✅ 已实现 | Principal / SecurityContext / AuthFlow 五阶段 / AuthAttempt / AuthEngine，全部在主认证包 |
| 单步流 | ✅ 已实现 | `StrategyAuthFlow` 扶正 `AuthStrategy`，form/basic/token/apikey 复用同一 SPI |
| CAS 自动化登录（纯 HTTP） | ✅ 已实现 | `auth.cas.CasAuthFlow` 六步握手 + 四个可插拔扩展点 |
| CAS demo（页面 + 本地 CAS Server） | ✅ 已实现 | `/mucp/cas/*`，演示账号 demo/mucp-demo |
| Redis/Kafka/文件域 | ⏳ 设计完成，未实现 | 见 `design-auth.md` §7，等部署形态明确 |

**maven 版本**：父 pom 与三个子模块全部 `2.0.0`。

---

## 1. 总体分层：控制面 / 数据面

```mermaid
flowchart TB
    subgraph L["上层（框架之外）"]
        Adapter["MCP Adapter / Controller / 页面"]
    end

    subgraph CP["MUCP 控制面"]
        Session["MucpSession<br/>能力门面"]
        Engine["AuthEngine<br/>认证状态机"]
        Builder["AbstractConnectionBuilder<br/>七阶段编排"]
        Driver["MucpDriver<br/>四步建连骨架"]
        Connector["Connector<br/>七步调用骨架"]
    end

    subgraph DP["数据面（不代理）"]
        Native["原生句柄<br/>HttpURLConnection / JDBC / JSch / Store"]
    end

    Adapter -->|invoke / prepared / verify| Session
    Adapter -->|认证流程| Engine
    Session --> Builder --> Driver --> Native
    Session --> Connector --> Native
    Connector -.->|AuthState 填充请求头| Native
```

**硬边界**：MUCP 只做"解析目标 → 认证 → 建连 → 携带授权 → 审计"，**不代理数据面流量**。
原始响应留在原生句柄与调用现场，预览进 `CapabilityInvocation`。

---

## 2. 建连七阶段（认证复用同一解析层）

```mermaid
flowchart LR
    A["0 ASSEMBLE<br/>模块+目录合并"] --> B["1 PARSE<br/>hint/url → Spec"]
    B --> C["2 RESOLVE<br/>Spec → Facts草稿"]
    C --> D["3 PROBE<br/>Facts → Verdict只读"]
    D --> E["3' SETTLE<br/>merge 唯一改判点"]
    E --> F["4 VERIFY<br/>驱动描述校验"]
    F --> G["5 LOAD<br/>确认驱动实例"]
    G --> H["6 CONNECT<br/>LOAD→openNative→AUTH→包装"]
    H --> I["7 SESSION<br/>Connection + sessionId"]
```

- `SETTLE`（原 `adopt`）是**定稿点**：`EndpointFacts.merge(verdict, catalog)` 是唯一改判入口；
  之后 Facts 只读。草稿/定稿是同一类型两态，不另设 `FactsDraft`。
- `ProbeReport` 只写三个 URL 标签，完整 evidence 由 `logBuilt` 钩子输出。

---

## 3. 两条 final 骨架（不可绕过）

### 3.1 驱动侧：`getConnection` 四步

```mermaid
flowchart LR
    L["load()<br/>确认 MucpDriver 实例"] --> O["openNative()<br/>子类钩子：建原生句柄"]
    O --> AU["authenticate()<br/>final：授权骨架"]
    AU --> N["newConnection()<br/>final：包装连接"]
```

- `authenticate` 是 **final**：mock 通过 `MockAuthStrategy` 装饰进入统一授权链，
  不覆写骨架（"驱动只交句柄，类型层面拼不出绕过授权的连接"）。
- `newConnection` 是 final：连接只能由骨架产生。

### 3.2 连接器侧：`invoke` 七步

```mermaid
flowchart LR
    V["校验连接/能力/参数"] --> R["过期预续期"]
    R --> Q["request()"]
    Q --> C["carryAuth()"]
    C --> X["execute()"]
    X --> J{"401?"}
    J -->|是且可续期| RN["renew + 重建请求 + 重试一次"]
    J -->|403| F["直接失败<br/>不续期"]
    RN --> REC["record 回填 sessionId/耗时"]
    X --> REC
```

- **401 才可续期**；403 是权限不足，直接失败，不空跑一次 `renew`。
- 401 续期后仍 401 → error 保留 `first=401, second=401`，不静默替换。

---

## 4. 认证内核：身份 / 会话 / 授权解耦

```mermaid
flowchart TB
    P["Principal<br/>身份（凭证只用引用）"] --> SC["SecurityContext<br/>活对象，可被多 Lease 共享"]
    SC --> E["AuthEngine<br/>认证状态机"]
    E --> AF["AuthFlow<br/>五阶段协议"]
    AF --> AT["AuthAttempt<br/>跨请求挂起态"]
    AT --> Store["AuthAttemptStore<br/>内存 / Redis"]

    SC -.->|AuthState 快照| V1["连接器<br/>统一消费"]
```

**四层模型**：

| 概念 | 职责 | 关键约束 |
|---|---|---|
| Principal | 身份主体 | 凭证只存 `credentialRef`，不存明文 |
| SecurityContext | 认证产物（活对象） | 包 `AuthState`；刷新对所有 Lease 立即可见 |
| AuthFlow | 认证协议状态机 | prepare → challenge → verify → refresh → revoke |
| AuthAttempt | 挂起态 | 一次性消费、TTL、防重放；多实例须共享 KV |

**单步流是状态机的特例**：`StrategyAuthFlow` 的 `challenge()` 恒为 NONE，
`verifyDirect()` 直接调老 `login()`——老驱动、老连接器、老 URL 一行不改。

---

## 5. AuthFlow 五阶段状态机

```mermaid
stateDiagram-v2
    [*] --> PREPARED: prepare
    PREPARED --> DONE: challenge=NONE → verifyDirect
    PREPARED --> AWAITING: challenge!=NONE → 存 attempt
    AWAITING --> VERIFY: resume(answer) 原子消费
    VERIFY --> DONE: AUTHENTICATED
    VERIFY --> AWAITING: CHALLENGE_AGAIN（换新 attemptId）
    VERIFY --> FAILED: 超限 / state 不符
    DONE --> DONE: 401 → refresh 回填
    DONE --> FAILED: revoke
```

**防重放三件套**：`AuthAttemptStore.take()` 原子消费 + `state` 一次性比对 + `attemptCount` 次数上限。
验证码错误必须**换新 attemptId 与新动态字段**，防止拿旧图暴力重试。

---

## 6. CAS 单点登录：纯 HTTP 六步（重点实现）

```mermaid
sequenceDiagram
    participant E as AuthEngine
    participant F as CasAuthFlow
    participant H as CasHttp(可注入)
    participant P as FormParser
    participant T as TicketValidator
    participant J as CookieJar

    E->>F: prepared(cas) → attemptId + state
    F->>H: 1. GET login?service=回调
    H-->>F: 登录页 HTML + CASTGC
    F->>P: 2. parse(html) → execution/lt/csrf
    F->>H: 3. POST 用户名密码 + 动态字段
    H-->>F: 302 Location: service?ticket=ST
    F->>F: 4. extractTicket(Location)
    F->>T: 5. validate(ticket, service)
    T-->>F: CasPrincipal(username, attributes)
    F->>H: 6. GET service?ticket（带业务域 Cookie）
    H-->>F: 业务系统 JSESSIONID
    F->>J: 按域隔离存储（CAS 域 ≠ 业务域）
    F-->>E: AuthOutcome → SecurityContext(AuthState=COOKIE)
```

**关键不变量**：

1. **不需要浏览器**：标准 CAS 登录页服务端渲染，动态字段在 HTML 源码里，正则即可解析。
   只有验证码 / JS 渲染 / 设备指纹三种例外需要外部能力，且都是扩展点。
2. **Cookie 按域隔离**：CAS Server 的 `JSESSIONID` 与业务系统的 `JSESSIONID` 同名，
   `InMemoryCookieJar` 按 host 存储，绝不把 CAS 会话 Cookie 带到业务系统（最常见 bug）。
3. **ticket 一次性**：只用于一次 `serviceValidate` 校验，用完即弃。

### 六个扩展点

| 扩展点 | 默认实现 | 何时替换 |
|---|---|---|
| `FormParser` | `RegexFormParser`（零依赖） | 非标准表单结构 |
| `TicketValidator` | `Cas20TicketValidator` | CAS 1.0 / REST / 自定义 attributes |
| `CookieJar` | `InMemoryCookieJar` | 多实例 → Redis；敏感环境 → 加密 |
| `BrowserAdapter` | `NoOpBrowserAdapter`（拒绝） | JS 渲染登录页，opt-in |
| `CasHttp` | `JdkCasHttp` | 测试注入假实现 / 自定义连接池 |
| `AuthAttemptStore` | `InMemoryAuthAttemptStore` | 多实例 → Redis |

---

## 7. demo 演示时序（页面 → CAS）

```mermaid
sequenceDiagram
    participant U as 用户/页面
    participant C as MucpController
    participant D as V2CasDemoService
    participant E as AuthEngine

    U->>C: GET /mucp/cas/scenario
    C-->>U: 协议/账号/六步说明/扩展点
    U->>C: POST /mucp/cas/run (user, pass)
    C->>D: run()
    D->>E: prepared → challenge → verifyDirect
    E-->>D: SecurityContext
    D-->>C: success + data(受保护页面) + trace(六步)
    C-->>U: JSON 结果
```

演示账号 `demo / mucp-demo`；内存假 CAS Server 每次生成不同的 `execution` 字段，
证明"单步表单策略做不到、认证状态机做得到"。生产环境把 `CasHttp` 换成
`JdkCasHttp`、把 attempt store 换成 Redis 即可真连，核心代码不变。

---

## 8. 目录结构与实现清单

```
com.omni.framework.mucp.auth/          ← 认证主架构（主认证包）
  ├─ Principal.java                  身份主体（凭证只用引用）
  ├─ SecurityContext.java            认证产物（活对象，内聚续期闭环）
  ├─ AuthFlow.java                   五阶段协议接口
  ├─ AuthAttempt.java                挂起态（一次性/TTL/防重放）
  ├─ PreparedAuth / AuthChallenge / AuthAnswer / AuthOutcome
  ├─ ChallengeType / FlowOptions
  ├─ AuthAttemptStore / InMemoryAuthAttemptStore
  ├─ StrategyAuthFlow              单步流（扶正 AuthStrategy）
  ├─ AuthEngine                        认证引擎门面
  └─ cas/                            CAS 自动化登录（重点实现）
       ├─ CasAuthFlow                 六步握手
       ├─ FormParser / RegexFormParser
       ├─ TicketValidator / Cas20TicketValidator / CasPrincipal
       ├─ CookieJar / InMemoryCookieJar
       ├─ BrowserAdapter / NoOpBrowserAdapter
       └─ CasHttp / JdkCasHttp
```

**认证状态机错误码**：`MUCP_AUTH_CHALLENGE_REQUIRED` / `MUCP_AUTH_ATTEMPT_EXPIRED`
/ `MUCP_AUTH_ATTEMPT_REPLAY` / `MUCP_AUTH_ATTEMPT_LIMIT` / `MUCP_AUTH_TOKEN_INVALID`
/ `MUCP_AUTH_REFRESH_FAILED` / `MUCP_AUTH_CAS_TICKET_MISSING` / `MUCP_AUTH_CAS_VALIDATE_FAILED`
/ `MUCP_AUTH_CAS_FORM_PARSE_FAILED` / `MUCP_AUTH_CAS_CAPTCHA_REQUIRED` / `MUCP_AUTH_BROWSER_REQUIRED`。

---

## 9. 契约测试（全绿）

- 编排内核：`mucp` 模块测试全绿。
- 认证内核 + CAS：`AuthArchitectureTest` 全绿。
- demo 端点：`sample` 模块 **19 个**集成测试全绿（含 3 个 CAS 端点测试）。
- `Main --brief`：**4/4** 成功，会话全部回收。

合计 **95/95**。

| 测试 | 锁定不变量 |
|---|---|
| `regexFormParserExtractsDynamicHiddenFields` | 正则只收 hidden 字段，动态值正确提取 |
| `casPureHttpHandshakeProducesSecurityContext` | 六步握手产出身份 + claims + COOKIE 态 + context 缓存 |
| `cookiesAreIsolatedByDomain` | CAS 域与业务域 Cookie 不互串 |
| `captchaTriggersChallengeAndResume` | 验证码触发 CHALLENGE_AGAIN + 挂起 |
| `attemptStoreTakeIsOneShot` | attempt 原子消费，防重放 |
| `attemptExpiresAndOverLimit` | TTL 与次数上限 |
| `singleStepFlowIsV1SpecialCase` | 策略经单步流产出等价 SecurityContext |
| `engineRejectsUnknownFlow` | 未注册 flow 快速失败 |
| `ticketExtractionHandlesFragment` | ticket 提取处理 query 与 fragment |
