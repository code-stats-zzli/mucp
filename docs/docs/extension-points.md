# MUCP 扩展点清单：现有能力与后续路线

> 本文区分两类：**已经可用的扩展点**（现在就能接，有稳定契约）与**后续待补的扩展点**（有触发条件，未到就不做）。
> 最后同步：2026-12-04。与 `architecture.md` 的关系：架构文档描述"系统现在怎么工作"，本文描述"以后怎么往外长"。

---

## 1. 扩展纪律

MUCP 把流程顺序锁在 `final` 骨架里，扩展只能走明确开口。判断一个新需求放哪里，先过这四条：

1. **改流程顺序** → 改骨架（`AbstractConnectionBuilder` / `AbstractDriver` / `AbstractConnector`），不要靠覆写某个钩子偷偷跳过步骤。
2. **改"值从哪来、放哪里、何时续期"** → `AuthStrategy` / `AuthCarrier` / `AuthContext`，不要改连接器。
3. **改"数据面结果怎么拿"** → 先确认 Adapter 是同进程还是独立进程，再决定是否引入引用协议；不要先造协议再找场景。
4. **任何新扩展点必须有默认实现，且默认行为等于当前行为**。否则老配置升级即变语义。

一条实践经验：能靠配置参数解决的，不要开新 SPI；能靠一个策略方法解决的，不要开新接口。

---

## 2. 现有扩展点（稳定契约）

### 2.1 按层速查

| 层 | 扩展点 | 开口 | 最小实现 | 不改变什么 |
|---|---|---|---|---|
| L1 意图 | 端点输入归一 | `EndpointSpec.of(hint, url, props)` | 传 URL + props | T2 解析与 T3 编码位置 |
| L2 事实 | 改判规则 | `EndpointFacts.merge(verdict, catalog)` | 置信度阈值 + sources | 探测器不写改判 |
| 探测 | 新探测器 | `Probe`（`id/order/supports/probe`）+ `config.registerProbe` | 返回 `ProbeVerdict`，没证据返回 `null` | SETTLE 的唯一改判点 |
| 定稿 | 改判策略 | `AbstractConnectionBuilder.settle(facts, verdict)` | 覆写后仍返回定稿 Facts | VERIFY/LOAD/CONNECT 只看定稿 |
| 编排 | 换单个阶段 | `resolve/probe/settle/verify/lookupDriver/connect` | 继承 `DefaultConnectionBuilder` 覆写一个方法 | 阶段顺序 |
| 编排 | 换整条流程 | `AbstractConnectionBuilder` 六个抽象方法 | 声明为 Bean 替换默认编排 | 三个入口仍 final |
| 驱动 | 新协议驱动 | `AbstractDriver.openNative/closeNative` | 建句柄、关句柄两件事 | AUTH 是 final，不能跳过 |
| 驱动 | 声明授权模式 | `authMode()` / `embeddedState()` | `LOGIN`（默认）/ `EMBEDDED` / `NONE` | 不写默认值就是 LOGIN |
| 驱动 | 授权态接句柄 | `adopt(handle, auth, credential)` | `auth.with(source, sink)` | 不决定"要不要授权" |
| 授权 | 新授权方式 | `AuthStrategy` 的 `id` + `login` | 一个方法；`renew/carrier/highRisk` 可选 | 连接器零改动 |
| 授权 | 新携带方式 | `AuthCarrier.carry(request, state)` | 由策略 `carrier()` 返回 | 方案枚举不开放 |
| 凭证 | 外部凭证源 | `CredentialVault.resolve(ref)` | 返回 `Credential` | 明文不进 URL/日志 |
| 连接器 | 新能力域 | `AbstractConnector` 的 `probe/describeCapabilities/request/execute` | `request` 可默认 null；必填参数放 `validate` | 授权填充/续期/审计由骨架给 |
| 连接器 | 拒绝判定 | `authRejected(result)` | 默认只认 401 | 403 由骨架直接失败 |
| 会话 | 会话存储 | `MucpSessionManager` | `open/get/close/closeAll/activeCount/sessionIds` | 能力调用只在 `MucpSession.invoke` |
| 移交 | 对接真实 MCP | `HandoffBridge.handoff(session, hint)` | 返回 `CapabilityHandoff` | 能力语义仍由框架外 Adapter 实现 |
| 注册 | 覆盖实现 | `DriverRegistry` / `ConnectorRegistry` / `AuthStrategyRegistry` | 优先级：内置 < SPI < 配置 < `register()` | id 唯一性校验 |
| 诊断 | 建连审计（临时） | `AbstractConnectionBuilder.logBuilt(...)` | 覆写接自己的审计系统 | Observability 端口落地后改用端口 |

### 2.2 两个最常用的组合

**加一个连接器域**：`ConnectorModule` 声明 protocols / systemTypes / 默认 auth → `MucpAssembler` 并入目录 →
驱动注册表绑定驱动 → 连接器实现 `probe` / `describeCapabilities` / `request` / `execute` → manifest 声明 capabilityHint。
不需要改三条骨架中的任何一行。

**加一种授权**：先试 `authStrategies[].template` + `options`（不写 Java）；确有协议差异才 `implements AuthStrategy`；
需要特殊携带方式再覆写 `carrier()`。`CUSTOM` 方案**必须**配自定义 carrier，否则默认实现抛 `MUCP_AUTH_FAILED`。

---

## 3. 后续待补扩展点

### 3.1 Observability 端口（P1）

**触发条件**：需要统一输出 metrics / tracing / audit，或接 Prometheus / OpenTelemetry；目前这些散在
`AbstractConnectionBuilder.logBuilt`、`AbstractConnector.record` 与 `DefaultMucpSessionManager` 的日志里。

**建议接口**：

```java
public interface MucpObservability {
    void connectionBuilt(ConnectionObserved ctx);   // connector/system/driver/confidence/elapsed
    void capabilityInvoked(InvocationObserved ctx); // sessionId/connector/capability/status/elapsed
    void authRenewed(AuthRenewObserved ctx);        // connector/endpoint/success/expiresAt
}
```

**默认实现**：`LoggingObservability`，行为与当前日志逐字一致；`MucpConfig` 暴露 `bindObservability(...)`。
**影响面**：三个骨架各加一次端口调用；不改 `CapabilityInvocation` 消息结构。
**明确不做**：在 `AbstractConnector.record` 里直接 import 指标 SDK——那会把基础设施绑进契约层。

### 3.2 `retryHint` / 退避提示（P1，小改动）

**触发条件**：调用方要做指数退避、重试预算或熔断，而目前只有 `success` 布尔与错误文本。

**建议接口**：给 `CapabilityInvocation` 加可选字段：

```java
private Long retryAfterMs;
private String retryReason;   // AUTH_401 / ENDPOINT_UNREACHABLE / ...
```

在 401 二次失败、端点不可达时由骨架填入；**骨架自己的重试策略不变**（仍只重试一次）。
退避节奏属于调用方策略，不进 MUCP 核心错误码。
**影响面**：消息类 + schema；对老消费者完全兼容（字段可空）。

### 3.3 并发与故障注入测试夹具（P1，工程性）

这不是生产 SPI，而是"扩展点的验证手段"。当前 75/75 覆盖语义，但没有并发竞争与故障注入。

**建议**：test-scope 的 `MucpTestKit`，提供可编排的 `FlakyDriver` / `FlakyConnector` / 可控时钟 / 可控 `ProbeEngine`，
锁定四类场景：`closeAll` 与在途 `invoke` 竞争、`WebSession` 状态读写、renew 失败后的保留旧态、403 不触发 renew。
**影响面**：只在 `src/test`，不改生产 API。

### 3.4 DataRef 结果游标（P2，有需求前提才做）

**触发条件**：MCP Adapter 是**独立进程**，且 `tools/call` 需要分页拿完整结果，不能把大对象塞进
`CapabilityInvocation.data`。同进程 Adapter 直接用 `data` 即可，不需要本扩展点。

**建议接口**：

```java
public final class DataRef {            // 可序列化的定位符，不含数据
    String sessionId;
    String invocationId;
    String kind;                        // rows / message / page / ...
    String cursor;
}

interface DataFetcher {
    DataPage fetch(DataRef ref, int offset, int limit) throws MucpException;
}
```

`CapabilityInvocation` 增加 `preview`（进模型上下文）与 `dataRef`（给 Adapter）；`fetch` 仍走连接器与原生句柄，
是一次独立、可审计的调用，不是把 MUCP 变成数据面代理。
**影响面**：invocation schema、会话级引用存储、close/TTL 时失效、fetch 鉴权、各域分页语义。
**明确不做**：在 Adapter 里直接拿 `nativeHandle()` 去读 JDBC / HttpURLConnection / JSch——那会让能力门面漏掉。

### 3.5 能力名版本化（P2）

**触发条件**：MCP 协议版本（如 2025-03-26 与 2025-06-18）同时在线，同名能力语义漂移。

**建议**：manifest 里把 `capabilityHint` 从字符串数组扩展为可选对象数组
`[{name, version, aliases}]`，保留字符串数组写法作为兼容；Adapter 负责把带版本的能力名映射到本地方 `cap`。
**不做**：给所有能力名全局加前缀——会一次打断所有现清单与调用方。

### 3.6 结构化证据存储（P2）

当前 `ProbeReport` 只把 `probeId / confidence / protocol` 写进 URL，完整 `ProbeVerdict`（含 evidence）
在 `logBuilt` 输出。若审计系统要求结构化留存，可加 `EvidenceStore` 端口，由 `logBuilt` 覆写点调用。
它应与 Observability 端口合并考虑，不要另起一套生命周期。

### 3.7 明确暂不做：`FactsDraft` 独立类型（P3）

`EndpointFacts` 同类型带 `sources`，已经表达"草稿 → 定稿"两态。只有出现多轮证据仲裁或人工确认流程时，
才值得引入独立草稿类型；现在做只会把三层参数模型拆散。

---

## 4. 新增扩展点的验收清单

任何新扩展点进入代码前，逐项打勾：

- [ ] 有默认实现，且默认行为与当前完全一致；
- [ ] 有契约测试锁定"新实现接进来后流程顺序没变"；
- [ ] 不改 `final` 骨架里的阶段顺序；
- [ ] 凭证与令牌原文不进入新接口的可观测字段；
- [ ] 在 `architecture.md` 与本文同步登记；
- [ ] 若涉及数据面，先写清楚部署形态（同进程 / 独立进程）再写接口。
