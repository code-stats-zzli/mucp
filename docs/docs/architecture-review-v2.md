# MUCP 架构评审：抽象、授权、职责、六步流程

> 评审基准：与 Netty / JDBC / SLF4J / Dubbo / Spring 这类成熟项目对照，只看四件事——**职责是否单一、抽象是否必要、扩展点是否稳定、流程是否只有一次转换**。
> 评审范围：`mucp` 核心 7609 行 + starter 152 行 + 测试 1004 行（51 个用例）。

---

## 0. 结论

**一句话**：骨架是对的（URL 唯一入口、连接即授权、驱动一步建连），但**流程缺少一个"上下文对象"承载各步产物**，导致配置在 3 种表示之间来回转换、6 个接口只有 1 个实现、1 个子系统与 4 个字段是死的。

| 维度 | 评分 | 判断 |
|---|---|---|
| 底层抽象 | 7 / 10 | JDBC 隐喻成立；`MucpUrl` 承担了不该承担的运行时配置 |
| 授权设计 | 6.5 / 10 | 三方法（id/login/fill）方向正确；缺续期、Cookie 双通道、scheme 字符串 |
| 职责划分 | 6 / 10 | `MucpConfig`（308 行）既当容器又当服务定位器；`MucpCatalog`（638 行）四职合一 |
| 扩展性 | 7 / 10 | 驱动/连接器/策略三个 SPI 干净；但"加一个数据库型号"仍要改 Java |
| 易用性 | 6 / 10 | 顶层 API 只有 `build(url, props)`，很干净；但**已解析端点还要手工转 URL**，4 处复制 |
| 代码质量 | 6.5 / 10 | 无反射滥用、敏感信息不入日志、不可变 URL；但死代码、双份校验、文档漂移 |
| 流程一致性 | 5 / 10 | 六步里 PROBE 结论被丢弃、LOAD 产物不下传、VERIFY 做两遍 |

**若只做三件事**：
1. 让 `ResolvedEndpoint` 自带 `toUrl()` / `toProps()`，并给 builder 加 `build(ResolvedEndpoint)` —— 一次消灭 4 处重复转换和 double resolve；
2. 把 `mock` / `timeoutMs` 从 URL 参数移到运行时配置 —— URL 恢复"用户写了什么"的语义；
3. 删掉死代码（`ConnectorResolver` + `ConnectorDownloader` + manifest 4 字段）和 `LoginAware` —— 少 3 个类型、少一条隐式约定。

---

## 1. 现状：一条链、12 个接口

```
MucpSessionBuilder.build(url, props)
  └─ MucpConnectorBuilder.build            PARSE → PROBE → VERIFY → LOAD → CONNECT
       ├─ MucpUrl.parse                    (1) 解析
       ├─ resolve/EndpointResolver         (2) 目录判定 + DefaultProbeEngine 网络探测
       ├─ IntegrityVerifier.verify         (3) 驱动描述签名
       ├─ MucpDriverManager.load           (4) Class 加载（产物被丢弃）
       └─ MucpDriverManager.getConnection  (5) MucpDriver.getConnection → login → 原生句柄
  └─ MucpSessionManager.open               (6) 会话登记
```

12 个接口中 **8 个只有一个实现**：`AuthBroker`、`CredentialVault`、`LoginAware`、`DriverRegistry`、`HandoffBridge`、`ProbeEngine`、`ConnectorRegistry`、`MucpSessionManager`。
真正需要多实现/用户扩展的只有 4 个：`MucpConnector`（公开返回类型）、`MucpDriver`、`ConnectorSpi`、`AuthStrategy`。

---

## 2. 底层抽象是否合理

### 2.1 三种"端点表示"是最大的转换成本

同一个端点在流程里有三份表示：

| 表示 | 位置 | 谁产生 | 谁消费 |
|---|---|---|---|
| `MucpConfig.EndpointConfig` | 配置模型 | YAML / starter | `EndpointResolver`（**且每次 connect 现场造一个临时对象**） |
| `ResolvedEndpoint` | 解析结果（20 字段 + sources） | `EndpointResolver` | `MucpConnectorBuilder`（拆成 7 个参数写回 URL） |
| `MucpUrl` | 唯一载体 | `parse` / `withResolved` ×4 | 驱动 / 连接器 / 会话 |

`MucpConnectorBuilder.resolve()` 里这段是典型信号：

```java
MucpConfig.EndpointConfig endpoint = new MucpConfig.EndpointConfig(); // 现场造 DTO
endpoint.setEndpoint(url.getHost());
...
return EndpointResolver.resolve("adhoc", endpoint, config.getCatalog());
```

一个只为"喂给解析器"而存在的临时配置对象，说明**解析器的入参类型选错了**：它应该直接吃 `MucpUrl`（或者 `MucpUrl` 应该带一个 `ConnectSpec`）。

### 2.2 转换损失：`ResolvedEndpoint → URL → 再解析`

上层拿到 `config.resolved(key)` 后，必须手工还原 URL 再交给 builder，builder 再解析、再 resolve 一遍。而且**还原是有损的**：`version`、`protocol`、`homeUrl`、`driverClassName`、`send*` 全部丢失，只能靠目录再补。

这段代码在 4 个地方一模一样（`Main`、`MucpController`、`MucpCapabilityService`、`MucpCoreTest`）：

```java
private static String urlOf(ResolvedEndpoint r) { ... }   // ×4
private static Properties propsOf(ResolvedEndpoint r) { ... } // ×4
```

顶级项目的判定标准很简单：**同一个领域对象如果需要 4 份相同的手工序列化代码，那是模型缺方法，不是使用者写错**。

### 2.3 `MucpUrl` 承担了三种语义

```java
url.withResolved(connectorId, systemKey, mucpDriverId, version, credentialRef, auth, homeUrl)
   .withPort(resolved.getPort())
   .withParam("driverClass", ...).withParam("mock", ...).withParam("timeoutMs", ...);
```

三个问题：
1. **7 个同类型字符串参数**，顺序写错编译器不报错；每加一个字段全链路改签名（14 参构造）。
2. **全局运行时配置被写进 URL**：`mock` / `timeoutMs` 来自 `MucpConfig`，却被塞进参数段，于是同一条 URL 在不同配置下语义不同，`url.isMock()` 变成隐式全局状态。
3. **一次 connect 造 4 个 MucpUrl 实例**（withResolved / withPort / withParam ×2），每次复制整张 map。

### 2.4 驱动类名有三个来源

| 来源 | 代码 |
|---|---|
| 目录 `versions[].class` | `EndpointResolver` → `driverClass` 参数 |
| 驱动 `options.driverClass` | `AbstractDriver.resolveDriverClassName` |
| URL 参数 `driverClass` | `AbstractDriver.resolveClass` |

优先级分散在两处（`resolveDriverClassName` + `resolveClass`），且 `BuiltinDatabaseDriver.defaultJdbcUrl` 又硬编码了一份"mysql/postgres/oracle/sqlserver → JDBC URL 模板"（`AbstractDriver.databaseDriverClass` 还有第三份类型映射）。README 说"加型号只改 YAML"——**数据库型号其实要改 2 个 Java 文件**。

**建议**：型号级 `jdbcUrlTemplate` + `driverClass` 全部进目录（`systems.<key>.urlTemplate`），Java 只做 `{host}/{port}/{database}` 替换。

### 2.5 结论

- **保留**：`MucpUrl` 作为唯一入口载体（这是对的，JDBC 同构）。
- **修正**：`ResolvedEndpoint` 升级为 `ConnectSpec`（不可变、带 `toUrl()/toProps()`），六步只填充它，不再回写 URL；`mock/timeoutMs` 移出 URL。
- **删除**：`MucpConfig.EndpointConfig` 在 builder 里的临时实例（解析器改吃 `MucpUrl`）。

---

## 3. 授权设计是否合理

### 3.1 三方法的方向是对的

`id()` / `login(url, credential)` / `fill(headers, info)` + `AbstractAuthStrategy` 默认前置/后置/填充，职责边界干净：**策略只解决"差异化登录信息"，不碰连接**。用户覆写一个方法即可，扩展性和易用性都达标。这点不需要改。

### 3.2 但有 5 个具体缺陷

**① scheme 是字符串，且与驱动声明双写**
- `BuiltinWebDriver.authScheme() = "form-cookie"`，同时 `DefaultAuthStrategies.FORM_COOKIE.id() = "form-cookie"` —— 同一事实两处声明，URL 指定 `auth: basic` 时驱动声明就是错的。
- `LoginInfo.isCookie()/isBasic()` 靠 `scheme.contains("cookie")` 判断行为，字符串拼错静默降级。

**建议**：`enum AuthScheme { COOKIE, BEARER, BASIC, PASSWORD }`，删除 `MucpDriver.authScheme()`（连接从 `LoginInfo`/`ConnectSpec` 拿方案，拿不到就是 `NONE`）。

**② Cookie 有两套通道，且摸 JVM 全局状态**

```java
CookieHandler.setDefault(cookies);   // BuiltinWebDriver：JVM 全局，后连的覆盖先连的
...
strategy.fill(headers, info);        // WebConnector：又显式写 Cookie 头
```

HttpURLConnection 会自动读 `CookieHandler` 发 Cookie，再叠加显式 `Cookie` 头 → **重复 Cookie 头**；两个 web 连接并发时互相串 Cookie。这是当前最应该修的缺陷（不是设计口味问题）。

**建议**：二选一。推荐保留 `CookieManager`（它能处理 `Set-Cookie` 的属性、路径、过期），删除 `fill` 里的 Cookie 分支；若坚持 header 填充，则删除 `CookieHandler.setDefault`，并把 Cookie 容器挂在 `WebSession` 上按连接使用。

**③ 授权生命周期缺失**
`LoginInfo.expiresAt` 一路搬到 `MucpConnector.authExpiresAt()` 和会话上，然后**没有任何代码读它**；401 没有重登、token 没有刷新。对一个"托管已认证会话"的框架来说，这是能力缺口而非细节。

**建议**：在 `fill` 之前加一个固定钩子 `refreshIfNeeded(info)`（默认 no-op），并把"401 → 重登一次 → 重放"作为连接器的统一策略（Web 连接器一处实现，策略不用改）。

**④ mock 逻辑泄漏进生产类**
- `DefaultAuthBroker` 里伪造 `mock-secret-not-a-real-credential`；
- `BuiltinWebDriver` 硬编码 `mucp-mock-session=1`。

**建议**：mock 归 `CredentialVault`（`MockCredentialVault` 装饰器）和 `AuthStrategy`（`MockLoginStrategy`），broker / 驱动不出现 `if (mock)`。

**⑤ `AuthBroker` 是单实现、双职责**
`credential()`（取凭证）+ `strategy()`/`login()`（执行策略）。前者属于 vault，后者属于 registry。现在驱动 `bind(AuthBroker, ...)` 之后要连续调两次（`strategy(url)` → `login(url, cred)`），同一个 URL 解析两遍。

**建议**：删 `AuthBroker`，驱动直接持有 `CredentialVault` + `DefaultAuthStrategyRegistry`；或者让 registry 提供 `LoginInfo login(url, credential)` 并保留 vault 注入。少一层、少一个接口。

### 3.3 `LoginAware` 是隐式约定，应删

```java
LoginInfo login = nativeHandle instanceof LoginAware ? ((LoginAware) nativeHandle).loginInfo() : null;
```

连接的授权态**寄存在原生句柄的类型上**：句柄实现 `LoginAware` 才有授权态，否则回落 `driver.authScheme()`。这带来三个后果：
- `DefaultMucpConnector` 里有 `instanceof` 分支（抽象泄漏）；
- `WebSession` 必须同时存 `LoginInfo` + `AuthStrategy` 两个字段给外部读；
- 任何新驱动想带授权态，必须先实现一个接口。

**建议**：`connection(url, handle)` 改 `connection(url, handle, auth)`，`auth` 是一个值对象 `AuthContext(strategy, info)`（可为 `AuthContext.none()`）。驱动建连时显式传入，连接只存一个字段。删 `LoginAware`、`WebSession` 退化为纯 Cookie 容器。

---

## 4. 接口是否多余：留 / 并 / 删

| 接口 | 实现数 | 判定 | 理由 |
|---|---|---|---|
| `MucpConnector` | 1 | **保留** | 公开返回类型，JDBC `Connection` 同构 |
| `MucpDriver` | 4 + 用户 | **保留** | 真 SPI |
| `ConnectorSpi` | 4 + 用户 | **保留但瘦身** | `protocols()`/`systemTypes()` 只被死代码使用；`capabilities()` 与 `manifest().capabilityHint` 重复 |
| `AuthStrategy` | 5 + 用户 | **保留** | 真 SPI |
| `CredentialVault` | 1 | **保留** | 真实扩展点（KMS / Vault / 加密文件） |
| `DriverRegistry` | 1 | 降为类 | 单实现；Spring 已提供替换缝 |
| `ConnectorRegistry` | 1 | 降为类（可留接口但标 internal） | 目前只有 ServiceLoader 一种来源 |
| `ProbeEngine` | 1 | **删（并入连接器注册表）** | 一次调用、无策略、无扩展需求 |
| `MucpSessionManager` | 1 | 降为类 | 本质是 `Map` + TTL 检查 |
| `HandoffBridge` | 1 | **删** | 45 行 DTO 组装，`session.toHandoff()` 一个方法即可 |
| `AuthBroker` | 1 | **删（见 3.2⑤）** | 双职责、单实现 |
| `LoginAware` | 1 | **删（见 3.3）** | 隐式约定 |

### 明确的死代码（可直接删，无调用者）

| 项 | 证据 |
|---|---|
| `ConnectorResolver`（47 行）+ `ConnectorDownloader`（32 行） | `MucpConfig.connectorResolver()` 全仓无调用 |
| `ConnectorManifest` 的 `entry` / `permissions` / `highRiskOperations` / `minRuntimeVersion` | 4 个字段 0 次读取 |
| `ResolvedEndpoint.driverJar` / `getSendProtocol()` | 0 次读取 |
| `AbstractConnector.MOCK_CONFIDENCE` 的"探测"语义 | 见 6.2：DB/SSH/Mail 的 `probe` 返回常量 |

### 文档漂移（一并修）

- `IntegrityVerifier` 注释引用 `MucpConfig.DriverConfig`（已不存在）；
- `MucpAutoConfiguration` 类注释写"六步编排器"，实际是五步（+会话在外层）；
- `MucpConnectorBuilder` 注释提到 `AuthBroker`，该类已不在其依赖中。

---

## 5. 职责分析

| 类型 | 行数 | 当前职责 | 问题 |
|---|---|---|---|
| `MucpConfig` | 308 | 配置模型 + 注册表容器 + 服务定位器 + 生命周期(`close`) + 校验 | 5 职合一；`setMock()` 置空 broker 后，**已 bind 的驱动仍持旧实例**（静默 bug）；`setConnectorRegistry` 同理 |
| `MucpCatalog` | 638 | 目录模型 + 查询 + merge + portIndex + 校验 | 4 职合一；`portIndex()` **每次调用重建**，而 `EndpointResolver` 每次 connect 都调 |
| `MucpConnectorBuilder` | 168 | resolve + probe + URL 回写 + 运行时参数注入 | 4 件事；`probe()` 名字下做了 resolve（目录判定），名不副实 |
| `MucpDriverManager` | 97 | descriptor 查找 + verify + load + getConnection | 与 builder 的 `verify()` **重复校验**；descriptor 查两次 |
| `YamlConfigLoader` | 311 | 加载 + merge + override + 类型强转 + mock overlay | 覆盖优先级规则与 `EndpointResolver` 各写一份 |

**最该拆的一个**：`MucpConfig`。它同时是"配置"和"对象图"，导致
- 循环依赖靠延迟 null 化解（`driverRegistry()` → `DefaultDriverRegistry` 构造 → `register` → `config.authBroker()`）；
- 后置 setter 绑定（`bindRegistries` / `setMock`）产生"绑定时快照"问题；
- 单测必须构造整个容器才能测一个解析器。

**建议**：拆成
```
MucpConfig        纯数据（catalog / endpoints / credentials / runtime options）
MucpRuntime       显式装配（registry + broker + vault + probe），构造后不可变
```
`MucpRuntime` 由 builder 持有，驱动/注册表只拿自己需要的那一个依赖，不要传整个 `MucpConfig`。

---

## 6. 六步流程：接口、组装、转换

### 6.1 逐步判定

| 步 | 输入 | 产出 | 下一步是否消费 | 问题 |
|---|---|---|---|---|
| PARSE | `String url` | `MucpUrl` | 是 | 无（两形态解析干净） |
| PROBE | `MucpUrl` + props | `MucpUrl`(补全) | 是 | **`SystemDescriptor` 只打日志就丢**；resolve 与 probe 混在一个方法；每次 connect 都真探测 |
| VERIFY | `MucpUrl` | `DriverDescriptor` | 是 | 与 `MucpDriverManager.verifyIfNeeded` 重复；builtin 无签名直接跳过（名存实亡） |
| LOAD | descriptor | `Class<?>` | **否** | 返回值被丢弃，驱动内部再 `load()` 一次（虽有缓存） |
| CONNECT | `MucpUrl` + credential | `MucpConnector` | 是 | 无（login 在驱动内，符合既定设计） |
| SESSION | connector | `MucpSession` | 是 | 复制 9 个字段；`session ↔ connector` 双向引用；`attachSession` 需 `instanceof` |

### 6.2 PROBE 步的真实性

四个连接器里，只有 `WebConnector.probe` 会真的发请求；`DatabaseConnector` / `SshConnector` / `MailConnector` 的 `probe` 无论是否 mock 都返回常量描述（`"MySQL wire handshake"` / `"SSH-2.0 (tcp probe)"`）。也就是说**六步里的 PROBE 在 3/4 场景下是装饰**，而系统类型判定实际发生在 `EndpointResolver`（端口指纹 + 目录）。

两种收敛方式（选一）：
- 承认"连接器不负责识别"，把 `ConnectorSpi.probe` 降级为可选（`Optional<SystemDescriptor>`），PROBE 步在目录已判定时跳过；
- 或者补真实探测（TCP 握手 + banner），但那属于新能力，不该混在本次重构里。

### 6.3 一次 connect 里的转换次数

```
YAML → CatalogLoader → MucpCatalog
                    → MucpConfig.EndpointConfig        (1)
EndpointConfig → EndpointResolver → ResolvedEndpoint     (2)
ResolvedEndpoint → 7 参 withResolved → MucpUrl            (3)
                 → withPort → MucpUrl                     (4)
                 → withParam ×3 → MucpUrl                 (5)(6)(7)
MucpUrl.params → driver: param("driverClass"/"jdbcUrl"/"mock"/"timeoutMs") (字符串再解析)
```

**缺的就是一个 `ConnectSpec`**：不可变、字段类型化、既是六步的上下文也是驱动的入参。有了它，上面 2→7 步全部塌缩成一次构造。

### 6.4 建议的最小改动（不改架构，只补缺口）

```java
// 1) 解析结果自带出口，消灭 4 份复制
ResolvedEndpoint.toUrl();          // mucp:system://host:port/subsystem
ResolvedEndpoint.toProps();        // credential / driver / auth

// 2) builder 直接吃解析结果，不绕 URL 字符串
MucpConnectorBuilder.build(ResolvedEndpoint spec)   // 内部不再 parse + resolve

// 3) 运行时参数不进 URL
final class RuntimeOptions { boolean mock; int timeoutMs; }  // 由 builder 注入驱动
```

改动量约 150 行，收益：删 4 处重复方法、去掉一次 resolve、URL 语义恢复干净。

---

## 7. 优先级

### P0（正确性 / 一周内）

1. **Cookie 双通道**：去掉 `CookieHandler.setDefault`，或去掉 `fill` 的 Cookie 分支（见 3.2②）。
2. **`mock` / `timeoutMs` 移出 URL**，改注入 `RuntimeOptions`（3 处调用点）。
3. **`ResolvedEndpoint.toUrl()/toProps()` + `build(ResolvedEndpoint)`**，删 4 处复制（见 6.4）。
4. **删死代码**：`ConnectorResolver`、`ConnectorDownloader`、manifest 4 字段、`ResolvedEndpoint.driverJar/getSendProtocol`。

### P1（抽象收敛 / 2–3 周）

5. `ConnectSpec` 取代"URL + params 字符串"作为流程载体（`MucpUrl` 保留给用户入口）。
6. `AuthContext(strategy, info)` 值对象 + `AuthScheme` 枚举 + 删 `LoginAware` / `MucpDriver.authScheme()`。
7. `MucpConfig` 拆 `MucpRuntime`（显式装配、不可变），消除 setter 后置绑定与绑定快照 bug。
8. `MucpCatalog` 拆 Model / Index / Validator（`portIndex` 缓存到目录构建期）。
9. 删 `AuthBroker`、`HandoffBridge`、`ProbeEngine`；`DriverRegistry`/`ConnectorRegistry`/`MucpSessionManager` 降为类。

### P2（能力补齐）

10. 授权续期：`refreshIfNeeded` + 401 重登重放。
11. 能力类型化：`CapabilityHandler<P, R>` + manifest 里声明参数 schema，替代 `Map<String,String>` / `Map<String,Object>`（现在样例 `MucpCapabilityService` 里的 `str()/num()` 强转就是证据）。
12. 会话回收：`DefaultMucpSessionManager` 没有定时清理，`activeCount` 含过期会话。

---

## 8. 不建议动的部分（这些是对的）

- **URL 是唯一入口载体**：请求/响应、驱动、连接器、会话都从它派生，没有第二套配置对象。
- **连接对象即完整授权态**：不存在"已连接未授权"的中间对象，`authorized(...)` 写方法已删干净。
- **驱动 `getConnection` 一步建连**：与 JDBC 同构，用户心智负担低。
- **`AuthStrategy` 三方法 + 默认实现**：扩展成本最低的设计，不要为了"更通用"再拆分。
- **错误码枚举 + 敏感信息不进日志**：`Credential.describe()`、`LoginInfo.toString()` 的处理符合安全基线。

---

## 9. 附：与顶级项目的对照

| 维度 | 顶级项目做法 | MUCP 现状 | 差距 |
|---|---|---|---|
| 流程上下文 | Netty `ChannelPipeline` 单一上下文对象逐跳传递 | 六步各自回读 URL/配置 | 中 |
| 扩展点数量 | SLF4J：1 个 SPIs；JDBC：2 个（Driver/DataSource） | 12 个接口（8 个单实现） | 中 |
| 配置不可变 | Spring Boot `@ConfigurationProperties` 绑定后只读 | `MucpConfig` 可 set 且影响已装配对象 | 高（有实际 bug） |
| 死代码容忍度 | 编译期检查 + 覆盖率门禁 | 1 子系统 + 4 字段无引用 | 低（易修） |
| 能力契约 | 强类型接口 / schema 校验 | `Map<String,String>` 进，`Map<String,Object>` 出 | 中 |

---

## 10. 落地记录（第 9 轮重构）

评审提出的 P0/P1 已按"URL 唯一传输格式、无中间对象、不新增重复类"三条硬约束落地。

| 项 | 结论 | 落点 |
|---|---|---|
| 三种端点表示反复转换 | 已收敛 | `ResolvedEndpoint.toUrl()` 是唯一出口；`MucpSessionBuilder.build(ResolvedEndpoint)` 跳过 PARSE/RESOLVE；Main / Controller / Service / 测试四处 `urlOf + propsOf` 全部删除 |
| 解析输入组装散在编排层 | 已收敛 | `EndpointResolver.resolve(key, MucpUrl, props, catalog)` 承接 hint / props 判定，编排层不再 new `EndpointConfig` |
| mock / timeout 写进 URL | 已移出 | 新增 `RuntimeOptions`，驱动 `bind(...)`、连接器 `configure(...)`、`ProbeRequest` 三处注入同一份实例 |
| `MucpConfig` 五职合一 | 已拆分 | 运行时参数独立为 `RuntimeOptions`；`MucpConfig` 只留目录、端点、凭证、策略与注册器 |
| `AuthBroker` 单实现双职责 | 已删除 | 策略注册表直接提供 `strategy(MucpUrl)`；驱动取策略后自己执行 `login`，少一层转发 |
| 死代码 | 已删除 | `ConnectorResolver`、`ConnectorDownloader`、`ResolvedEndpoint.driverJar` |
| URL 保留参数不生效 | 已修 | `?auth= / ?credential= / ?driver= / ?version= / ?connector=` 直接提升为 URL 字段（原先只能靠 withResolved 写入） |
| 驱动管理器持有配置 | 已改为静态 | `MucpDriverManager` 只剩 `registerDriver / loadDriver / getConnection(url, credential)` 三个静态入口，一张全局 `id → 驱动` 表；目录推断、签名校验、凭证解析回归注册表与配置侧（第 10 轮） |

**明确不采纳的两条评审建议**（与"无中间对象"冲突）：

1. `ConnectSpec` 六步上下文 —— 与"URL 是唯一传输格式"重复，会再造一个需要同步的载体。用 `toUrl()` 单出口解决同一问题。
2. `AuthContext` 值对象 —— 连接上 `authInfo() + authStrategy()` 两个只读方法已经够用，加值对象只是多一层包装。

**保留的接口**（评审曾建议删，但确认有真实扩展诉求）：`Probe` / `ProbeEngine`（探测是核心扩展点）、
`LoginAware`（连接读授权态的唯一途径）、`HandoffBridge`（MCP 移交，Main 与 Controller 实际调用）。

**P2 未做**：能力参数强类型化（`Map<String,String>` → 类型化请求）、会话定时回收。当前靠 TTL 惰性回收，
能力参数由各连接器自行校验，暂不构成正确性问题。
