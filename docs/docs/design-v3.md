# MUCP 设计 v3：三段参数模型与七阶段执行流

> 目标：信息只存一处、转换只发生在三处、每层入参职责唯一。
> 约束来源：URL 唯一传输格式、无中间对象、无半成品连接、配置类自动注册。

---

## 1. 四条硬约束

| # | 约束 | 判定方式 |
|---|---|---|
| C1 | 一个信息只有一个主位置 | 出现第二处可写副本即为违规 |
| C2 | 一个对象只有一个生产者 | 出现第二个 `new`/setter 写入者即为违规 |
| C3 | 转换只在三个阶段边界发生 | 阶段内部不得改变字段归属 |
| C4 | URL 只作为边界格式 | 层间传递不得依赖 URL 反解 |

违反任意一条，都会出现"两边都能读、以谁为准"的判断——这正是当前转换逻辑发散的根因。

---

## 2. 分层与依赖方向

```
L0 装配层   ConnectorModule → DefaultDriverRegistry → MucpDriverManager(静态表)
                 │ 只向 L1 暴露目录（MucpCatalog）与驱动实例（按 id 取）
                 ▼
L1 意图层   EndpointSpec        （用户写了什么，不做推断）
                 │
                 ▼
L2 事实层   EndpointFacts       （每字段一个生效值 + 来源）
                 │
                 ▼
L3 建连层   MucpUrl + Credential → MucpConnection
                 │
                 ▼
L4 会话层   MucpSession
```

依赖单向：L4 不回头读 L2，L3 不读 L1，L0 不认识 L2/L3 的类型。
任何"反向读取"都会让某层变成隐式全局状态。

---

## 3. 数据对象契约

### 3.1 EndpointSpec（L1，用户意图）

替代现在的 `MucpConfig.EndpointConfig` + `Properties` + 裸 URL 字符串三个入口。

```java
public final class EndpointSpec {
    private final String key;            // 端点别名，必填
    private final String host;           // 网络坐标
    private final Integer port;          // 可为空，由目录补
    private final String path;           // 库名 / 站点路径
    private final String connectorId;    // 显式指定（可空）
    private final String systemKey;      // 显式型号（可空）
    private final String version;        // 显式版本段（可空）
    private final String driverId;       // 显式驱动（可空）
    private final String auth;           // 授权策略 id（可空）
    private final String credentialRef;  // 凭证坐标，不是凭证值
    private final String homeUrl;        // 可空
    private final Map<String, String> params; // 业务参数：useSSL / database / charset
}
```

工厂只有三个，全部收敛到同一形态：

```java
EndpointSpec.of(String key, String url)                  // 用户写 mucp:... 或 host:port
EndpointSpec.of(String key, EndpointConfig config)       // YAML / Java Bean
EndpointSpec.of(String key, EndpointConfig c, Properties p) // 旧入口兼容，内部转字段
```

**不变量**
- 不含 `mock` / `timeout` / `ttl`：运行时开关归 `RuntimeOptions`。
- 不含探测结论：那是 L2/L3 的产物。
- 不做任何推断：host 为空就是空，等 RESOLVE 报错或补默认。
- `params` 只放业务参数；控制字段一律是字段。

### 3.2 EndpointFacts（L2，解析事实）

即现有 `ResolvedEndpoint` 的收敛版。

```java
public final class EndpointFacts {
    String key;
    String connectorId;     // 必填（RESOLVE 后）
    String systemKey;       // 必填
    String driverId;        // 必填
    String host;  Integer port;  String path;
    String version;         // 可空
    String auth;            // 可空，none 表示建连即认证
    String credentialRef;   // 可空
    String homeUrl;         // 可空
    Map<String, String> params;    // 业务参数，原样透传
    Map<String, String> sources;   // 每个字段的来源：user / catalog / probe / default
}
```

**相对现状的删除**
- `protocol` 的副本：Spec / EndpointConfig / URL 都不再存协议，只保留 Facts 里的**生效值**
  （由目录 `System.protocol` 决定，用户不可写）。理由见 §10：连接器自述与首页拼装需要它，
  否则每个连接器都要自己硬编码协议。
- `sendProtocol` / `sendHost` / `sendPort`：全仓 0 次读取。
- `driverClassName`：从"URL 参数"改回字段；且不再下传给驱动（见 5.2）。

**唯一写入者**：`EndpointResolver.resolve(EndpointSpec, MucpCatalog)`。
探测要改判时，不直接 set，而是走 `Facts.merge(verdict)`（见 3.3）。

**唯一出口**：`toUrl()`，只允许被 L3 与日志/移交调用。

### 3.3 ProbeVerdict（L2→L3，探测结论）

现有 `SystemDescriptor` 语义不清（既是结论又是标签）。收敛为"结论 + patch"：

```java
public final class ProbeVerdict {
    String probeId;
    String connectorId;      // null = 不表态
    String systemKey;        // null = 不表态
    String version;          // null = 不表态
    String protocol;
    String homeUrl;
    int confidence;          // 0-100
    boolean recognized;      // 是否识别出任何已知系统
    boolean needsCredential;
    String evidence;         // 可截断，只用于诊断
    List<String> capabilityHint;
}
```

**合并规则集中在一处**（`EndpointFacts.merge(verdict, explicitConnector)`）：

| 条件 | 动作 |
|---|---|
| 用户显式指定 connector | connector 不变；system 可细化，但必须仍属该 connector，否则忽略 |
| 未显式 + `recognized` + `confidence ≥ 70` | 采用探测的 connector/system/version/homeUrl |
| 未显式 + `30 ≤ confidence < 70` | 只补 `version` / `homeUrl`，不改 connector |
| `confidence < 30` 或未识别 | 全部忽略，保留解析结果 |

规则之外不允许任何地方再判 `explicitConnector`。

### 3.4 MucpUrl（L3，边界格式）

**允许存在的三个位置**：用户输入的字符串、L3 建连入参、日志与 MCP 移交输出。
**禁止**：层间传递时反解 URL；用 `withParam` 传内部控制信息。

保留的字段：`connector / system / driver / version / credential / auth / homeUrl` + 业务 params。
删除传递用途的 `driverClass`（见 5.2）。

探测快照：`probeId / probeConfidence / probeProtocol` 允许作为**只读标签**留在 URL 上（连接与诊断要展示），但必须满足：唯一写入者是 builder 末尾，且**没有任何代码用它做决策**。这是快照，不是通道。

### 3.5 Credential（L3，凭证值）

- `credentialRef` 是坐标，可出现在 Spec / Facts / URL，到处传都安全。
- `Credential` 是值，只允许出现在 CONNECT 调用与驱动内部，不进任何中间对象、不进日志。

### 3.6 信息归属矩阵

| 信息 | 主位置 | 允许的只读副本 |
|---|---|---|
| key | EndpointSpec | Facts.key、Session |
| host / port / path | EndpointSpec → Facts | URL（仅 L3） |
| connector / system / version / driver | EndpointFacts | URL（仅 L3） |
| auth 策略 id | EndpointFacts | URL（仅 L3） |
| credentialRef | EndpointSpec → Facts | URL（仅 L3） |
| 业务参数 | EndpointSpec → Facts | URL（仅 L3） |
| 探测结论 | ProbeVerdict | URL 上的 probeId/confidence/protocol（只读快照） |
| mock / timeout / ttl / secret | RuntimeOptions | 无副本，经 `bind` 注入 |
| 驱动元数据（class/source/sha） | DriverDescriptor | 无 |
| 驱动实例 | MucpDriverManager 静态表 | 无 |
| 授权态（token/cookie/过期） | `AuthState`（在原生句柄里） | 连接只读转发 `authState()` |

---

## 4. 七阶段执行流

| # | 阶段 | 入参 | 出参 | 失败码 | 幂等 |
|---|---|---|---|---|---|
| 0 | ASSEMBLE | MucpCatalog + Bean | 驱动表就绪 | `CONNECTOR_NOT_FOUND` / `INTEGRITY_FAILED` | 是 |
| 1 | PARSE | String url 或 EndpointConfig | EndpointSpec | `URL_INVALID` | 是 |
| 2 | RESOLVE | EndpointSpec + Catalog | EndpointFacts | `CONNECTOR_NOT_FOUND` / `EP_NOT_REACHABLE` | 是 |
| 3 | PROBE | ProbeRequest(Facts, RuntimeOptions) | ProbeVerdict → merge 成新 Facts | 不失败，降级为低置信度 | 是 |
| 4 | VERIFY | DriverDescriptor | 无 | `INTEGRITY_FAILED` | 是 |
| 5 | LOAD | DriverDescriptor | MucpDriver | `CONNECTOR_NOT_FOUND` | 是，只查表不加载类 |
| 6 | CONNECT | MucpUrl + Credential | MucpConnection | `AUTH_REQUIRED` / `AUTH_FAILED` / `EP_NOT_REACHABLE` | 否 |
| 7 | SESSION | MucpConnection | MucpSession | `SESSION_EXPIRED` | 否 |

### 4.1 编排器形态：抽象模板 + 默认实现

流程在抽象类 `AbstractConnectionBuilder` 里，`DefaultConnectionBuilder` 只是"用 `MucpConfig` 填实现"的默认子类。

```java
// 抽象层：三段入口 final，统一进同一骨架
public final MucpConnection build(String url, Properties props) → build(spec(url, props));
public final MucpConnection build(EndpointSpec spec)            → build(resolve(spec));
public final MucpConnection build(EndpointFacts facts) {
    long started = System.currentTimeMillis();
    ProbeVerdict verdict     = probe(facts);                        // 3 PROBE
    EndpointFacts merged     = settle(facts, verdict);              // 3' SETTLE：定稿
    DriverDescriptor desc    = verify(merged);                      // 4 VERIFY
    MucpDriver driver        = lookupDriver(desc);                   // 5 LOAD
    MucpConnection connection = connect(merged, verdict, driver);    // 6 CONNECT
    logBuilt(merged, verdict, desc, started);
    return connector;
}
```

```java
// 默认实现：只填阶段，不持有流程
public class DefaultConnectionBuilder extends AbstractConnectionBuilder {
    @Override protected EndpointFacts resolve(EndpointSpec spec) { return EndpointResolver.resolve(spec, config.getCatalog()); }
    @Override protected ProbeVerdict probe(EndpointFacts facts)  { return config.probeEngine().probe(...); }
    @Override protected EndpointFacts settle(EndpointFacts f, ProbeVerdict v) { return f.merge(v, config.getCatalog()); }
    @Override protected DriverDescriptor verify(EndpointFacts f) { ...签名校验... }
    @Override protected MucpDriver lookupDriver(DriverDescriptor d) { return MucpDriverManager.driver(d.getId()); }
    @Override protected MucpConnection connect(...)               { return driver.getConnection(encode(f, v), credential(f)); }
}
```

骨架里不出现表达式级转换，转换各自只有一处：

| 转换 | 收在哪个方法 | 说明 |
|---|---|---|
| T1 归一 | `spec(url, props)` | 抽象层给默认实现（`adhoc`），可覆写来源名 |
| T2 解析 | `resolve(spec)` | 纯函数 |
| 合并结论 | `settle(facts, verdict)` | 唯一改判落点；默认实现的 merge 仍是唯一规则入口 |
| T3 编码 | `encode(facts, verdict)` | 默认实现私有：`facts.toUrl()` + 探测快照 |
| 凭证解析 | `credential(facts)` | 默认实现私有：坐标 → 值 |

扩展方式按粒度二选一：

| 想改什么 | 怎么做 |
|---|---|
| 换某一步（缓存、审计、换探测策略） | `extends DefaultConnectionBuilder`，覆写对应阶段方法 |
| 换整条编排（不同顺序、跳过校验） | `extends AbstractConnectionBuilder`，实现六个阶段 |

`MucpSessionBuilder` 与 Spring 的 `@Bean` 都以 `AbstractConnectionBuilder` 为类型，
用户声明一个自定义 Bean 即可整体替换默认编排。

### 阶段 0：ASSEMBLE（启动，唯一有副作用的一次）

```java
for (ConnectorModule m : ServiceLoader.load(ConnectorModule.class)) {
    catalog.merge(m.catalog());                     // 连接器 + 型号 + 默认 auth
    registry.register(m.driver(), m.authStrategy());// 反射实例化 + configure + bind
}
MucpDriverManager.registerDriver(...);              // 静态表
registry.validate();                                // 绑定、唯一性、默认驱动
```

不变量：装配完成后 `catalog` 与驱动表只读；运行期不再 `register`。

### 阶段 1：PARSE

只做字符串 → 结构，不推断、不查目录。

```java
EndpointSpec spec = EndpointSpec.of("adhoc", url);
```

校验只有两条：url 可解析、host 非空（否则 `URL_INVALID`）。

### 阶段 2：RESOLVE

纯函数：`(EndpointSpec, MucpCatalog) → EndpointFacts`，无 IO、无网络、无探测。

判定顺序（逐字段独立）：`用户显式 > 端点指纹 > 目录默认 > 连接器默认型号`。
结束后三个必填字段必须齐全，否则抛 `CONNECTOR_NOT_FOUND` 并给出候选列表。

**这一步不允许访问驱动、不允许发网络请求**——探测是下一步的事。

### 阶段 3：PROBE

```java
ProbeVerdict verdict = probeEngine.probe(new ProbeRequest(facts, runtime));
EndpointFacts finalFacts = facts.merge(verdict);   // 合并规则唯一入口
```

探测器可插拔（`Probe` SPI），按顺序执行、取置信度最高者；单个体失败不影响整体。
**探测失败不阻断建连**：`confidence=0` 即视为无结论。

### 阶段 4：VERIFY

只做供应链校验：download 来源必须有 sha256 + signature，签名不正确直接拒绝。
内置/classpath 来源无签名即视为可信（与现状一致）。

### 阶段 5：LOAD

```java
MucpDriver driver = MucpDriverManager.driver(facts.driverId);   // 只查表：实例存在即可
```

**这一层不调 `loadDriver`，也不调 `driver.load()`**。编排层只保证 `MucpDriver` 实例可用，
不关心底层驱动类（JDBC 驱动等）是否已加载，更不替驱动提前 `Class.forName`。

类加载发生在驱动的 `getConnection` 内（`AbstractDriver` 里 `openConnection(load(), ...)`），
即"谁使用、谁加载"：驱动建连时才知道自己需要哪个类，加载失败也由驱动给出原因。

**不再把 Class 名回写 URL**。驱动类名由驱动自身声明（`spec.options.driverClass` 或子类默认），
registry 在 `configure()` 时已注入，URL 传 `driverClass` 属于第三条冗余通道。

### 阶段 6：CONNECT

```java
MucpUrl url = ProbeReport.apply(facts.toUrl(), verdict);      // T3 + 快照，唯一编码点
Credential credential = vault.resolve(facts.credentialRef);    // 坐标 → 值，只在这一次
MucpConnection conn = driver.getConnection(url, credential);    // 实例已持有，不再二次查表
```

驱动内部：`openConnection(load(), url, credential)` → 需要登录的执行 `strategy.login(url, credential)` → 句柄持有 `AuthState` → 连接通过 `句柄::authState` 读到最新态。
建连完成即完整，上层拿不到"已连接未授权"的状态。

### 阶段 7：SESSION

`sessionManager.open(conn)`，会话与连接 1:1。会话层不再读取 Facts 或 URL。

---

## 5. 转换矩阵

### 5.1 只允许的三次转换

| 转换 | 位置 | 方向 | 备注 |
|---|---|---|---|
| T1 归一 | PARSE | 三种输入 → EndpointSpec | 唯一获准读 `Properties` 的地方 |
| T2 解析 | RESOLVE | EndpointSpec → EndpointFacts | 纯函数，可缓存 |
| T3 编码 | CONNECT 前 | EndpointFacts → MucpUrl | 唯一允许构造 URL 的地方 |

### 5.2 明确删除的转换

| 现有转换 | 为什么删 |
|---|---|
| `Properties` → `EndpointConfig` → `MucpUrl` → `EndpointResolver` 再解析 | 同一信息三次搬家；`resolve(key,url,props,catalog)` 与 `resolve(key,EndpointConfig,catalog)` 两个重载是症状 |
| `ResolvedEndpoint.toUrl()` → `withResolved(7 个 String)` | 7 个同类型参数顺序不可校验，且与 T3 重复 |
| `driverClass` 写入 URL → 驱动 `resolveClass()` 读回 | 驱动已由 registry `configure`，属第三条通道，删 |
| `ProbeReport.apply` 把 evidence/capabilities 编码进 URL params 再解码 | 有损（截断 200、逗号 join）；结论走对象，URL 只留快照 |

### 5.3 边界编码（非转换）

只发生在对外输出：日志、诊断接口、MCP 移交。允许从 Facts/Verdict 生成展示用 URL 或 JSON，但生成物不得回流为输入。

---

## 6. 自动注册模型

### 6.1 一个类声明一个连接器域

```java
public final class DatabaseModule implements ConnectorModule {

    @Override public String connector() { return "database-connector"; }

    @Override public String defaultSystem() { return "mysql"; }

    @Override public MucpDriver driver() {
        return new BuiltinDatabaseDriver();       // 只 new，不含逻辑
    }

    @Override public AuthStrategy auth() {
        return DefaultAuthStrategies.PASSWORD;    // 建连即认证也要有显式策略
    }
}
```

> 与初稿的差异：不引入 `ConnectorModule` 注解（与接口语义重复），`catalog()` 也不再返回型号清单——
> 型号是数据（YAML / 配置中心），模块只声明"我是谁、默认型号、用哪个驱动、默认怎么登录"。

三条规则：

1. **一个类一个连接器域**，不是"一个驱动一个类"。驱动、型号、默认授权同属一个域，一起声明才不会出现"驱动注册了但连接器不存在"。
2. **方法体只有 `new` 和字面量**。这是装配声明（composition root），不是业务类；任何 `if`/IO 都说明它该拆出去。
3. **ServiceLoader 发现**，`META-INF/services/com.omni.framework.mucp.module.ConnectorModule` 一行。
   配置侧的 `mucpDrivers` 只做"换实现 / 换默认标记"，不再需要"同 id 同实现只更新元数据"这条分支。

### 6.2 与现有机制的关系

| 现有 | 保留？ | 处理 |
|---|---|---|
| `@MucpDriverBinding` | 保留 | 驱动身份仍写在驱动类上，`ConnectorModule` 只负责把它交给 registry |
| ServiceLoader 扫 `MucpDriver` | 删除 | 改扫 `ConnectorModule`，一次拿三件套 |
| `mucpDrivers` 配置覆盖 | 保留 | 只允许换 className / source / defaultDriver |
| Spring Bean 驱动 | 保留 | starter 把 Bean 包装成 `ConnectorModule` 注册 |

---

## 7. 迁移计划

三个 PR，每个都能独立回归，失败可单独回退。

### PR1 关通道（不改结构，只删双读）

- `driverClass` 不再写入 URL；`AbstractDriver.resolveClass` 只读 `load()` 结果。
- `ProbeReport.apply` 只写 `probeId / probeConfidence / probeProtocol` 三个快照字段。
- `MucpUrl.withParam` 加 `@Deprecated`，仅剩业务参数与快照使用。

**验证**：`mvn -o test` 全绿；Main 冒烟 4/4；新增断言——`facts.toUrl().param("driverClass") == null`，且四类驱动仍能建连。

### PR2 对象收敛

- `ResolvedEndpoint` → `EndpointFacts`：删 `protocol/send*`，`driverClassName` 归位，加 `merge(verdict)`。
- `SystemDescriptor` → `ProbeVerdict`：`null` 表示不表态，`recognized` 显式化。
- 合并规则从 `DefaultConnectionBuilder.settle()` 移进 `EndpointFacts.merge()`。

**验证**：新增三个用例——置信度 90 改判连接器、置信度 50 只补版本、显式 connector 不被覆盖。

### PR3 入口归一

- `EndpointSpec` 落地；`EndpointConfig` 变成它的 YAML 绑定形态（或直接替换）。
- 删除 `EndpointResolver.resolve(key, url, props, catalog)` 重载。
- `DefaultConnectionBuilder.build(String, Properties)` 改为 `build(EndpointSpec)`，字符串入口在 `MucpSessionBuilder` 里调 `EndpointSpec.of`。

**验证**：Main / Controller / Service / 测试四处入口全部走 Spec；全量 55+ 测试通过。

### 每步的 DoD

- 编译零警告新增
- 测试数不减少，新增用例覆盖本次改动
- `Main --brief` 四类连接器全通
- 文档中对应章节更新（本文件 + README 扩展点表）

---

## 8. 验收标准

| 项 | 标准 |
|---|---|
| 信息唯一性 | 全仓 grep 每个控制字段，写入点 ≤1 |
| 转换次数 | 一次 build 只有 T1/T2/T3 三次转换 |
| 层次依赖 | `import` 图无 L4→L2、L3→L1 的反向边 |
| 探测可扩展 | 新增 `Probe` 实现不改任何现有类，只加 ServiceLoader 一行 |
| 授权完整性 | 不存在"已连接未授权"状态；401 由策略续期后重试一次 |
| 自动注册 | 新增一个连接器域只需一个 `ConnectorModule` 类 + services 文件 |

---

## 9. 不做清单

| 建议 | 不做的理由 |
|---|---|
| `ConnectSpec` 建连上下文 | 与 `(MucpUrl, Credential)` 重复，等于把已删除的中间层请回来 |
| 把 `RuntimeOptions` 塞进建连入参 | 已由 `bind` 注入驱动；入了参就变成"每次建连带一份配置" |
| URL 完全移除 params | 业务参数（useSSL、database）必须能透传，删了就得另造参数通道 |
| 事实层做缓存 | 解析是纯函数，缓存属于上层优化；过早缓存会掩盖"解析依赖运行期"的设计错误 |

---

## 10. 落地记录（v3 已执行）

三个 PR 合并为一次重构落地，`mvn -o test` 63 个用例全绿，`Main --brief` 四类连接器 4/4。

### 10.1 实际落点

| 设计项 | 落点 | 说明 |
|---|---|---|
| T1 归一 | `EndpointSpec.of(...)` 三个工厂 | 唯一读 `Properties` 的地方；解析只做字符串 → 字段 |
| T2 解析 | `EndpointResolver.resolve(spec, catalog)` | 删掉 `resolve(key, url, props, catalog)` 重载；纯函数 |
| T3 编码 | `EndpointFacts.toUrl()` + `MucpUrl.Builder` | 字段有名，取代 7 个同类型参数的 `withResolved` |
| 探测结论 | `probe.ProbeVerdict` | 取代 `message.SystemDescriptor`；null = 不表态 |
| 合并规则 | `EndpointFacts.merge(verdict, catalog)` | 从 `DefaultConnectionBuilder.settle()` 移入，builder 不再判归属 |
| URL 快照 | `ProbeReport.apply` 只写 3 个字段 | 删掉 evidence / capabilities / version 的 URL 编码 |
| 驱动类名通道 | 删除 | `AbstractDriver.getConnection` 只读 `load()`，URL 不再带 `driverClass` |
| 编排器形态 | `builder.AbstractConnectionBuilder` | 三段入口 final；六阶段 protected 抽象方法；骨架只做阶段调用 |
| 默认编排 | `builder.DefaultConnectionBuilder` | 只填阶段实现（目录/探测/注册表/凭证），不持有流程；SESSION/Spring 均以抽象类型注入 |
| LOAD 语义 | 只查表确认实例 | 不调 `loadDriver`、不调 `load()`；底层驱动类由驱动建连时加载 |
| 自动注册 | `module.ConnectorModule` × 4 + services | 装配时先并入连接器身份，再绑定驱动，最后校验 |

### 10.2 三处对设计稿的校准

1. **`protocol` 留在 Facts**：协议不由用户写、不进 URL，只在事实层存生效值（与 host / port 同级）。
   删掉的是 Spec / EndpointConfig / URL 三处副本；若连 Facts 也删，连接器自述就只能硬编码协议
   （邮件域曾出现目录 `imaps` 与自述 `imap` 不一致）。
2. **`ConnectorModule` 不加注解**：若加 `@ConnectorModule(connector=...)` 注解，与 `implements ConnectorModule` 语义重复；
   模块声明的型号清单改为"目录数据"，代码只保证连接器不悬空——这正是 §6.1 要解决的问题。
3. **`merge` 的显式判定读 `sources`**：`merge(verdict, catalog)` 内部判断 `user` / `probe` 来源，
   不让调用方传 `explicitConnector` 布尔值。用户显式写下的 `system` 与 `connector` 同权，
   探测不得把 `github` 改成连接器默认型号。

### 10.3 验收

| 项 | 结果 |
|---|---|
| 信息唯一性 | 控制字段写入点：Spec/Config（用户输入）→ Facts（生效值）→ URL（仅 T3） |
| 转换次数 | 一次 build 只有 T1（按需）/ T2 / T3，PROBE 不再编码 URL |
| 层次依赖 | `resolver` 不 import `builder`；`probe` 只依赖 facts 与 catalog；`url` 不依赖 resolver |
| 探测可扩展 | 新增 `Probe` 只实现 4 个方法 + 注册，不改引擎与 builder |
| 授权完整性 | 建连即授权；401 由策略续期重试一次，连接对象不变 |
| 编排可替换 | 骨架 `final`，六个阶段方法 `protected`；默认实现可只覆写一步，也可整体替换 Bean |
| 类加载时机 | 编排层零 `Class.forName`；契约测试断言整条链只 load 一次、且不早于建连 |
| 自动注册 | 新增域 = 一个 `ConnectorModule` 类 + services 一行 + 目录型号数据 |

---

## 11. 连接与能力的边界（对齐 JDBC）

设计稿早期把 `invoke` 放在 `MucpConnection` 上，等于把 `createStatement().executeQuery()` 压成一步。
后果是连接对象同时管生命周期和协议细节：改一个能力要动连接实现，换连接实现又会牵动协议。

v3.2 按 JDBC 的三层拆开，并且让语句**持有**连接：

| JDBC | MUCP | 职责 |
|---|---|---|
| `Connection` | `MucpConnection` | 连接生命周期、原生句柄、授权态读取、`close()` |
| `Statement` | `CapabilityStatement`（`connection.statement()` 取） | 持有连接、发请求、执行能力 |
| `ResultSet` | `CapabilityInvocation` | 一次调用的结果 |

```java
MucpConnection connection = builder.connect(config.fact("github"));
CapabilityStatement statement = connection.statement();   // 等价 conn.createStatement()
CapabilityInvocation invocation = statement.invoke("fetchPage", params);
statement.close();                                        // 只关语句，连接仍可用
connection.close();
```

### 11.1 四处约束

1. **`MucpConnection` 没有 `invoke`**：接口只剩读元信息、读授权态、`statement()`、`close()`。
   能力名清单也从连接移到 `statement().capabilities()`——清单是语句的事，不是连接的事。
2. **语句持有连接**：`CapabilityStatement` 记住"用哪条连接"，调用时不再传连接。
   这与 JDBC 一致，也避免调用方替框架保管上下文。
3. **能力对象仍是共享单例**：`Connector` 由注册表持有，只接连接、不持有连接。
   语句是每连接的轻量壳，真正发请求的还是那一个无状态能力对象——不让单例退化成会话级对象。
4. **调用契约由模板固定**：`AbstractConnector.invoke` 是 `final` 模板——前置校验（连接必须打开）→
   子类 `execute` → 回填 `connectorId / sessionId / elapsedMs` → 审计日志。子类只实现 `execute`，
   改不了契约，也不会漏记审计。

### 11.2 与 6 步流程的关系

CONNECT 阶段产出的是"能用的连接"，不是"能用的语句"：

```
6 CONNECT  → MucpConnection（原生句柄已就绪、授权已完成）
             └ statement() → CapabilityStatement   每次新建，持有该连接
7 SESSION  → MucpSession（会话托管，1:1 绑定连接）
```

`MucpSessionManager.invoke(sessionId, ...)` 仍是会话层便捷入口，内部展开为
`connection(sessionId).statement().invoke(...)`，不新增第三条调用通道。

### 11.3 为什么 builder 叫 ConnectionBuilder

编排产出的对象是 `MucpConnection`，叫 `ConnectorBuilder` 名不副实；`Statement` 由连接产出
（JDBC 的 `createStatement()`），不该由 builder 代劳。因此抽象层是
`AbstractConnectionBuilder`、默认实现是 `DefaultConnectionBuilder`，产物与名字一致。

---

## 12. 授权层：一个可编程面，其余声明式

### 12.1 三个正交维度

授权不是一件事，是三件互不相干的事。v3.2 之前把它们塞进同一个 `AuthStrategy` 接口
（`login` + `fill` + `renew`），结果是 `BASIC` 策略在 `preLogin` 造了一次 `Authorization` 头，
又在 `fill` 里判断一次 `isBasic`——同一个定义写了两遍。

| 维度 | 回答的问题 | 开放程度 | 承载类型 |
|---|---|---|---|
| **取值** | token / cookie 从哪里来 | 唯一可编程面 | `AuthStrategy#login` |
| **携带** | 放进 Cookie 头、Authorization 头、query，还是签个名 | 默认查表 + 可替换 | `AuthScheme` + `AuthCarrier` |
| **续期** | 过期后怎么再来一次 | 默认再取一次 | `AuthStrategy#renew` |

```java
public interface AuthStrategy {
    String id();
    AuthState login(MucpUrl url, Credential credential) throws MucpException;   // 唯一实现方法
    default AuthState renew(MucpUrl url, Credential credential, AuthState expired) { return login(url, credential); }
    default AuthCarrier carrier() { return AuthCarrier.byScheme(); }            // 签名/多头/query 才覆写
    default boolean highRisk() { return false; }
}
```

携带方式从"五个分支的死代码"改成默认实现 + 扩展点：

```java
connection.auth().carry(AuthRequest.of("GET", target));
// 默认 SchemeCarrier 按方案查表；CUSTOM 由策略自带的 carrier 处理
```

### 12.2 四层使用方式

| 层 | 你要做什么 | 生效机制 |
|---|---|---|
| **L0** | 什么都不写 | 解析链落到连接器域默认（Web→form-cookie、DB/SSH→password、Mail→imap-password） |
| **L1** | URL 加 `?auth=token-header` | 取内置策略 |
| **L2** | yaml 写 `template: form-login` + 参数 | 参数化内置，不写 Java |
| **L3** | `implements AuthStrategy` 一个方法 | 或继承 `FormLoginStrategy` 只覆写一个钩子 |

L0 与 L1 的差别只在有没有写 `auth`；L1 与 L2 的差别只在参数从哪来（默认 vs 配置）；
L2 与 L3 的差别只在有没有需要编程的差异。**四层共用同一份实现**。

### 12.3 策略 = 模板 + 参数

内置策略不是五个独立的类，是"模板 + 默认参数"：

```java
DefaultAuthStrategies.FORM_COOKIE == new FormLoginStrategy("form-cookie", FormLoginOptions.defaults());
```

配置只是换参数，模板不变：

```yaml
authStrategies:
  - id: corp-sso
    template: form-login          # form-login / token-exchange / basic / api-key / password
    options:
      loginPath: /sso/login
      usernameField: loginName
      passwordField: pwd
      scheme: cookie
      headerName: X-Corp-Token    # 非标准头名，不改方案
    fields:                       # 额外表单字段
      rememberMe: "1"
    headers:
      Referer: https://corp.example.com/
  - id: acme-device
    class: com.acme.DeviceFlowStrategy   # 没有模板覆盖的场景才写类
```

### 12.4 四层来源与解析链

注册优先级（后覆盖前，与 JDBC `DriverManager` 一致）：

```
内置模板默认  <  SPI 文件  <  配置  <  代码 register()
```

解析链三段，**末段必须是无认证**：

```java
AuthStrategy resolve(MucpUrl url) {
    if (url.getAuth() 非空)      return get(url.getAuth());        // 取不到就报错，不降级
    String domain = catalog.defaultAuth(url.getConnectorId());
    return domain == null ? NoAuth.INSTANCE : get(domain);         // 不是 form-cookie
}
```

> 修正的一处真实缺陷：改造前 `get(null)` 硬编码返回 `form-cookie`，
> 而 `ConnectorModule#auth()` 声明的域默认只是注册进表里、没有人按域查询——
> "按域兜底"是靠 Web 域的 id 恰好也叫 `form-cookie` 才成立的。

### 12.5 连接只交出授权上下文

```java
AuthContext auth = connection.auth();          // 唯一方法，永不为 null
auth.state();    // 方案 + 值 + 表头 + 有效期
auth.carrier();  // 值放哪里（默认按方案查表，可被策略替换）
auth.mode();     // LOGIN / EMBEDDED / NONE
```

改造前 `MucpConnection` 有 6 个授权方法（`authScheme / authInfo / authStrategy / authTokenRef /
authExpiresAt / isAuthorized`），其中 4 个是 `authInfo()` 的字段转发，`isAuthorized()` 是
`nativeHandle != null`（恒为 true）。现在收敛为 1 个；无认证统一用 `AuthContext.none()`，
不再有 `null` / `none()` / `isNone()` 三套表达。

授权态仍活在句柄里（续期只更新句柄），连接持有构造时注入的 `AuthContext` 值，
由它的 `stateSource` 实时读取——不再 `instanceof` 探测"句柄有没有实现某个接口"，
`LoginAware` 标记接口随之删除；外层 `Supplier<AuthContext>` 也已删除。

---

## 13. 授权在驱动骨架里，不在某个域里

### 13.1 修掉的一处结构性缺口

v3.2 里授权是 Web 驱动的私有流程：`BuiltinWebDriver` 自己取策略、执行 `login`、把授权态塞进
`WebSession`，另外三个驱动直接 `connection(url, handle)` 返回，于是：

- 数据库用密码认证过了，会话记录里却写着 `auth=none`；
- `ConnectorModule#auth()` 为 DB / SSH / Mail 声明的 `password` / `imap-password` 从未生效；
- 新增一个域时，"认证该放哪"没有位置可放——要么照抄一遍 Web，要么干脆没有。

根因不在实现，在分层：授权被当成"某类系统的差异逻辑"，而它是每条连接都有的阶段。

### 13.2 建连模板：四步，授权固定在内

```java
public final MucpConnection getConnection(MucpUrl url, Credential credential) throws MucpException {
    Class<?> driverClass = load();                              // LOAD
    Object handle = openNative(driverClass, url, credential);    // CONNECT：子类唯一钩子
    AuthContext auth = authenticate(url, credential, handle);             // AUTH：final，骨架执行
    return newConnection(url, handle, auth);                     // 连接必然带授权上下文
}
```

`authenticate` 与 `newConnection` 都是 final，驱动拿不到构造连接或跳过 AUTH 的权限——
"绕过授权拼一个连接"在类型层面不成立。mock 也走策略装饰（`MockAuthStrategy`），不覆写 AUTH。
认证失败时骨架负责回收已建句柄。

### 13.3 三种模式，跳过是一次声明

| 模式 | 含义 | 谁用 |
|---|---|---|
| `LOGIN`（默认） | 解析策略链 → `login` → 可填充的授权态 | Web、任何新驱动 |
| `EMBEDDED` | 认证已在原生建连里完成，只登记结果 | 数据库 / SSH / 邮件 |
| `NONE` | 明确不认证 | 内网服务、mock |

```java
public class MqDriver extends AbstractDriver {
    protected Object openNative(...) { return factory.create(url.getHost(), url.getPort()); }
    protected void closeNative(Object handle) { ((MqHandle) handle).close(); }
    // 授权：不写。默认 LOGIN 已给出完整流程
}
```

新增域零行授权代码即有：URL `?auth=` 解析、域默认兜底、策略执行、携带方式、审计字段。
要关掉写一行 `authMode()`；要换成协议内认证写 `EMBEDDED`。

### 13.4 连接器侧：授权同样是固定步骤

`carryAuth` 不再只是"子类要记得调的工具"，而是骨架固定执行的步骤：

```java
AuthRequest request = request(connection, capability, safeParams);
if (request != null) carryAuth(connection, request);   // 骨架执行，子类无法跳过
```

`WebConnector` 因此不再自己拼头：它只提供 method、target 与会话容器里的 Cookie。
完整的七步模板、钩子表与 401 重试语义见 §15。

### 13.5 顺带修正

`AuthScheme` 补 `PASSWORD`（凭据在原生协议内传递，没有可填充的头）与 `CUSTOM`
（携带方式由策略决定）。默认携带方式遇到 `CUSTOM` 直接报错，而不是静默发出一个未授权请求。

---

## 14. 会话是门面，管理器是注册表

### 14.1 之前的三合一

`MucpSessionManager` 同时干了三件事：注册与生命周期、取连接、执行能力。于是同一动作有两条路
（`manager.invoke(id, ...)` 与 `connection(id).statement().invoke(...)`），样例里就已经分叉。
`MucpSession` 则是一个纯 DTO——拿到会话办不了事，只能回管理器。

### 14.2 切分后的边界

| | 职责 | 方法 |
|---|---|---|
| `MucpSession` | 操作门面 | `invoke(capability, params)` / `capabilities()` / `connection()` |
| `MucpSessionManager` | 注册表与生命周期 | `open` / `get` / `close` / `closeAll` / `activeCount` / `sessionIds` |

调用路径因此只有一条：`manager.get(id).invoke(...)`，门面糖是 `builder.session(id)`。

### 14.3 关闭为什么留在管理器

TTL 回收与 `closeAll` 都需要注册表，而会话不持有注册表。若让 `session.close()` 真正注销，
它必须反向调用管理器——`message` 包依赖 `session` 包，分层倒置。所以关闭是
`manager.close(session.getSessionId())`，会话只回答"我能执行什么"。

---

## 15. 能力调用模板与续期闭环（v3.3 落地）

### 15.1 修掉的第二个同构问题

§13 修的是"授权不在建连骨架里"。同一问题在数据面还存在：`AbstractConnector.invoke`
虽然已是模板，却只固定了"校验 → execute → 回填 → 审计"；授权填充、过期预续期、
401 重试都埋在 `WebConnector.execute` 里，`carryAuth` 只是个 protected 工具，
骨架自己不调用它。新增连接器依然拿不到完整流程，只能得到一个"不支持"异常。

修法与驱动侧对称：**骨架收权，子类只描述请求与发一次请求**。

### 15.2 七步模板

```java
public final CapabilityInvocation invoke(MucpConnection connection, String capability,
                                         Map<String, String> params) throws MucpException {
    // 1 连接校验  2 能力名校验（manifest）  3 参数校验（validate 钩子）
    if (authExpiring(connection) && renew(connection)) { /* 4 过期预续期 */ }

    AuthRequest request = request(connection, capability, safeParams);   // 5 子类：组请求
    if (request != null) carryAuth(connection, request);                  // 6 骨架：授权落位
    CapabilityInvocation result = execute(connection, capability, safeParams, request);

    if (authRejectionStatus(result) == 403) {                              // 7a 权限不足，不续期
        return record(connection, capability, forbidden(capability, result), started);
    }
    if (authRejected(result) && renew(connection)) {                      // 7b 401 续期重试一次
        // 重建 request → 重新 carryAuth → 再执行一次；仍 401 则明确失败
    }
    return record(connection, capability, result, started);               // 回填 + 审计
}
```

| 钩子 | 默认 | 覆写者 |
|---|---|---|
| `supports` | manifest 能力名匹配 | 无需 |
| `validate` | null（通过） | Database / SSH |
| `authExpiring` | `state().expired()` 且有策略 | 无需 |
| `request` | null（无请求对象） | Web |
| `carryAuth` | final，调 `auth().carry` | 不可覆写 |
| `execute(conn,cap,params,request)` | 桥到旧三参数 | 四个内置连接器 |
| `authRejected` | data.status == 401（403 直接失败） | 无需 |
| `renew` | `auth().renew()` | 无需 |
| `record` | private | 不可覆写 |

旧三参数 `execute` 保留为兼容桥，第三方连接器不会因这次改造编译失败。

### 15.3 WebConnector 的职责收缩

改造前它自己做：能力名判断、参数取值、mock、过期续期、Cookie 生成、`carryAuth`、
发请求、401 重试、结果包装。改造后只剩 `request()` 与 `execute()` 两个钩子：

- `request()` 写 method / target / 会话 Cookie，**不接触 token**；
- `execute()` 用 `auth.resolvedTarget()` / `auth.headers()` 发一次 HTTP 往返；
- `renewIfExpired` / `authorize` / `send` 里的 `carryAuth` / 自有的 401 重试全部删除。

新增签名、多头、query token 都只改策略的 `carrier()`，连接器一行不动。

### 15.4 续期闭环收进 AuthContext

上一版把续期入口留在 `WebSession`，连接器骨架若要通用续期就会认识域类型。
现在建连期把续期所需的全部东西装进 `AuthContext`：

```java
AuthContext.login(state, strategy, url, credential)
           .with(session::authState, session::refresh);
```

| 字段 | 用途 |
|---|---|
| `state` / `stateSource` | 建连快照 + 实时读源 |
| `stateSink` | 续期结果回填句柄 |
| `strategy` / `url` / `credential` | 续期全部输入（凭证无 getter） |

`renew()` 调策略重取、写回句柄、返回新值；没有策略时原值返回，
因此所有连接器都可以无条件调用，不会 `instanceof` 探测句柄类型。

### 15.5 关于默认值的取舍

`AuthMode.LOGIN` 是默认，`request()` 默认 null、`renew()` 无策略时空操作——
"跳过"始终是显式声明。代价是测试夹具 `CountingDriver` 原本只验证类加载，
改造后真的执行了登录，因此显式声明了 `NONE`。这与 §13 的取舍一致：能力默认存在。

### 15.6 验证

- `mvn -o test`：**72/72**（mucp 64 + sample 8），`Main --brief` 4/4
- 新增用例：`newConnectorInheritsFullInvokePipelineFromSkeleton`（只实现两个钩子的连接器，
  断言 Bearer 头由骨架填充、审计字段回填、能力名/参数校验生效）
- 新增用例：`authContextRenewsAndWritesBackToHandle`（策略被调用一次、结果回填句柄、连接读到最新态）
- LIVE 登录分支另用本地 HTTP 服务实测：`POST /login` 收到表单体，返回 `Set-Cookie` 被解析为授权态

完整架构说明见 `docs/docs/architecture.md`（非提纲版本，含组件地图、对象模型、错误模型与扩展指南）。
