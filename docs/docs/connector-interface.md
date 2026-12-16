# MUCP Connector 契约（v3.3 当前实现）

> 本文描述代码里的真实接口，不是 v1 设计稿。完整架构见 `architecture.md`。

连接器是 MUCP 的**能力层**：它把某个目标系统的原生协议封装成统一能力调用，
让上层无需理解每种协议的细节。它与驱动的分工是：

| | 驱动 `MucpDriver` | 连接器 `Connector` |
|---|---|---|
| 时机 | 建连期 | 每次能力调用 |
| 职责 | 建原生句柄 + 执行授权 | 发一次请求 + 包装结果 |
| 输入 | `MucpUrl` + `Credential` | `MucpConnection` + 能力名 + 参数 |
| 输出 | `MucpConnection` | `CapabilityInvocation` |
| 骨架 | `AbstractDriver` 四步（final） | `AbstractConnector` 七步（final） |

> `Connector` **不再有** `connect(config)`、`authenticate(connection, credentialRef)`、
> `close(connection)` —— 建连与授权属于驱动，关闭属于连接本身。

---

## 1. 必备接口

```java
public interface Connector {
    String id();                                   // 如 web-connector
    void configure(RuntimeOptions runtime);        // 注入 mock / 超时，默认空实现
    List<String> protocols();
    List<String> systemTypes();
    List<String> capabilities();                   // 来自 manifest.capabilityHint
    ProbeVerdict probe(EndpointFacts facts) throws MucpException;
    CapabilityHint describeCapabilities(Endpoint endpoint) throws MucpException;
    CapabilityInvocation invoke(MucpConnection connection, String capability,
                                Map<String, String> params) throws MucpException;
    ConnectorManifest manifest();
}
```

### 1.1 probe(EndpointFacts)

- 入参是**已解析的事实**而不是裸 endpoint：连接器要的是 host/port 与业务参数，不是待反解的字符串。
- **MUST** 无副作用只读；**SHOULD** 带超时。
- 只填确认的字段，没看到的留 `null`；置信度由目录指纹与自述共同决定
  (`AbstractConnector.SELF_CONFIDENCE = 90`)。
- `verdict(systemKey, protocol, evidence, confidence)` 辅助方法自动带上 manifest 的能力线索。

### 1.2 describeCapabilities(Endpoint)

只给**线索**，能力语义由 MCP Adapter 细化。内置实现统一返回
`new CapabilityHint(system, id(), manifest().getCapabilityHint())`。

### 1.3 invoke(connection, capability, params)

这是能力调用唯一入口；在 `AbstractConnector` 里是 `final`，契约不可绕过：

1. 连接非 null 且未关闭；
2. 能力名在 manifest 的 `capabilityHint` 中（清单为空时兼容放行）；
3. `validate()` 返回 null；
4. 授权已过期则先续期；
5. `request()` 生成请求描述；
6. **骨架调用 `carryAuth()`** 写入授权；
7. `execute()` 发一次请求；403 直接失败，401 才续期并重发一次（仍 401 则明确失败）；
8. 回填 `sessionId` / `connectorId` / `elapsedMs` 并写审计日志。

`Connector` 接口的默认 `invoke` 实现是拒绝（`MUCP_CAPABILITY_NOT_SUPPORTED`），
供不继承基类的轻量实现使用。

---

## 2. 继承 AbstractConnector 后的钩子

| 钩子 | 签名 | 默认 | 说明 |
|---|---|---|---|
| `supports` | `boolean supports(String cap)` | manifest 匹配 | 一般不用写 |
| `validate` | `String validate(String cap, Map<String,String> params)` | `null` | 返回错误文本即失败 |
| `authExpiring` | `boolean authExpiring(MucpConnection c)` | 过期且有策略 | 一般不用写 |
| `request` | `AuthRequest request(MucpConnection c, String cap, Map<String,String> p)` | `null` | 返回 null 表示本域没有可填充请求 |
| `carryAuth` | `void carryAuth(MucpConnection c, AuthRequest r)` | final | **骨架固定调用** |
| `execute` | `CapabilityInvocation execute(c, cap, p, AuthRequest r)` | 桥到旧三参数 | 子类必答 |
| `authRejected` | `boolean authRejected(CapabilityInvocation r)` | status ∈ {401,403} | 一般不用写 |
| `renew` | `boolean renew(MucpConnection c)` | `auth().renew()` | 无策略时空操作 |
| `record` | private | — | 回填与审计不可覆写 |

`AuthRequest` 是协议中立的可写面：`method` / `target` / `headers` / `query`，
`resolvedTarget()` 把 query 拼进目标地址。签名策略需要 method 与 target，
因此不能只给一个 `Map<String,String>` 头集合。

**连接器不认识授权方案**：值放哪里由 `AuthCarrier` 决定，默认按 `AuthScheme` 查表；
自定义携带方式来自策略的 `carrier()`。连接器里没有 token / Cookie / Basic 判断。

---

## 3. CapabilityInvocation

能力执行失败**用结果对象返回，不抛异常**——这样调用方拿得到 `connectorId` 与审计字段。

```java
CapabilityInvocation.ok(capability, data);       // success=true
CapabilityInvocation.fail(capability, error);    // success=false，带 error 文本
```

| 字段 | 谁写 |
|---|---|
| `capability` / `success` / `data` / `error` | 子类的 `execute` |
| `sessionId` | 骨架 `record`（从连接读） |
| `connectorId` | 骨架 `record`（从 `id()` 读） |
| `elapsedMs` | 骨架 `record`（计时） |

`data` 是结果摘要，不是数据面本体（如 Web 的 `bodyPreview` 截断 2048 字节）。
`authRejected` 默认读 `data.get("status")`，所以 HTTP 类连接器应把状态码放进 data。

---

## 4. Connector Manifest

分发包 **MUST** 携带 `manifests/<id>.json`，字段见 `schemas/connector-manifest.schema.json`。核心字段：

| 字段 | 含义 |
|---|---|
| `id` / `version` | 连接器标识与版本 |
| `protocols` | 支持的原生协议 |
| `systemTypes` | 支持的目标系统类型 |
| `capabilityHint` | 能力名清单——骨架 `supports()` 的依据 |
| `permissions` | 权限声明（网络、文件、命令等） |

> 驱动类名/版本/下载 URL/`sha256`/`signature` **不属于**连接器清单，它们属于 driver 配置，
> 由驱动自己在加载时管理。四大类（web/database/ssh/mail）各默认关联一个驱动，
> 四大类下再按 `systemTypes` 分小类。

---

## 5. 错误映射

| 连接器场景 | MUCP 错误码 | 处理方式 |
|---|---|---|
| 目标不可达 / 超时 | `MUCP_EP_NOT_REACHABLE` | 抛异常（探测阶段） |
| 协议不匹配 | `MUCP_PROTOCOL_UNKNOWN` | 抛异常（解析阶段） |
| 未找到连接器 | `MUCP_CONNECTOR_NOT_FOUND` | 抛异常 |
| 签名/哈希失败 | `MUCP_CONNECTOR_INTEGRITY_FAILED` | 抛异常 |
| 需要凭证 | `MUCP_AUTH_REQUIRED` | 建连期抛 |
| 认证失败 | `MUCP_AUTH_FAILED` | 骨架统一包裹 |
| 会话失效 / 连接关闭 | `MUCP_SESSION_EXPIRED` | `invoke` 前置校验抛 |
| 能力不支持 | `MUCP_CAPABILITY_NOT_SUPPORTED` | `supports` 拒绝或旧钩子抛 |
| 能力执行失败（SQL 错、命令失败、401） | — | `CapabilityInvocation.fail(...)` 返回 |

**规则**：骨架阶段用异常，数据面执行用结果对象。两者不要混用。

---

## 6. 生命周期与并发

```text
Registry 发布 → 装配进目录 → probe → （驱动建连）→ invoke* → 连接关闭 / TTL 回收
```

- 连接器实例 **MAY** 被多会话共享，因此 **MUST NOT** 在实例字段上保存连接、请求或授权态；
- 每次调用只使用入参；`DefaultCapabilityStatement` 每次 `invoke` 都新建；
- mock 分支由 `mock()` 读运行时选项，不写进 URL。

---

## 7. 新增连接器的最小步骤

1. 继承 `AbstractConnector`，构造器传 manifest id；
2. 实现 `probe` 与 `describeCapabilities`；
3. 有可填充请求就实现 `request()`，没有就默认返回 `null`；
4. 实现四参数 `execute()`，只用 `AuthRequest` 的描述发请求；
5. 必填参数写在 `validate()`；
6. 在 manifest 的 `capabilityHint` 声明能力名；
7. 写 `ConnectorModule` 子类声明这个域（protocols / systemTypes / capability / 默认 auth），并登记到 `META-INF/services`。

契约测试 `newConnectorInheritsFullInvokePipelineFromSkeleton` 展示了只有两个钩子的连接器
如何自动获得授权填充、校验与审计。

---

## 8. 与 v1 契约的差异

| v1 | v3.3 现状 | 原因 |
|---|---|---|
| `connect(config) -> Connection` | 驱动 `MucpDriver.getConnection` | 建连属于驱动，连接器只执行能力 |
| `authenticate(connection, credentialRef)` | `AbstractDriver.authenticate` + `SecurityContext` | 授权是建连固定步骤，不是连接器方法 |
| `close(connection)` | `MucpConnection.close()` | 连接自己幂等关闭，会话回收在管理器 |
| `SystemDescriptor` | `ProbeVerdict` + `EndpointFacts` | 事实与结论分离，证据不再编码进 URL |
| `invoke(connection, capability)` 无骨架 | 七步模板 + 结果对象 | 授权、续期、审计不可绕过 |
