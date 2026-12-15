# MUCP v1 运行时全链路：从配置到能力调用

> 这份文档只回答一个问题：**一个 MUCP 进程从启动到执行完一次能力调用，中间到底发生了什么。**
>
> 所有配置片段、日志、返回值都来自本仓库的真实运行（`mucp-spring-boot-sample` + `mucp-default.yml`），
> 不是示意图，可以按第 12 节逐条复现。

---

## 0. 一分钟版本

```text
application.yml ─┐
mucp-default.yml ─┼→ CatalogLoader 解析 → MucpCatalog（连接器/型号/驱动/指纹）
代码注解/Bean ────┘                          │
                                            ├→ DefaultDriverRegistry（反射实例化 + 校验）
Endpoints ──→ EndpointResolver（逐字段取第一个非空）→ ResolvedEndpoint（带 sources）
                                            │
connect(endpointKey) → 驱动取连接 → 探测 → 校验清单/签名 → 授权 → 会话 → 能力移交
invoke(sessionId, 能力名, 参数) → 连接器执行 → 结果
```

四句话概括四个阶段：

| 阶段 | 什么时候 | 谁在做 | 产出 |
|---|---|---|---|
| 配置装载 | 容器启动 | `MucpConfigAdapter` + `YamlConfigLoader` | `RuntimeConfig`（目录 + 端点 + 凭证） |
| 端点解析 | 启动，校验之后 | `EndpointResolver` | `Map<key, ResolvedEndpoint>`，每个字段带来源 |
| 驱动装配 | 启动，解析之后 | `DefaultDriverRegistry` | `id → DriverDescriptor(实例)` |
| 连接与调用 | 每次请求 | `DefaultMucpRuntime` | `MucpResult` / `CapabilityInvocation` |

---

## 1. 全链路一张图

```text
┌────────────────────────────── 启动（只做一次） ──────────────────────────────┐
│                                                                              │
│ ① mucp-default.yml（classpath）                                              │
│ ② mucp.overlay-config（可选文件）                                            │
│ ③ application.yml 的 mucp.*（同一份 schema）                                 │
│ ④ @MucpDriverBinding / @Bean 驱动 / MucpDriverCustomizer                     │
│                    │                                                         │
│                    ▼                                                         │
│           YamlConfigLoader.loadBase → applyRaw × N → finish                  │
│                    │            │              │                             │
│                    │            │              └─ 校验 + EndpointResolver     │
│                    │            └─ CatalogLoader.mergeInto（逐字段覆盖）      │
│                    ▼                                                         │
│              RuntimeConfig { catalog, endpoints, credentials, resolved }     │
│                                                                              │
│  DefaultDriverRegistry：ServiceLoader 扫描 → 目录覆盖 → Bean 登记 → validate  │
│                                                                              │
└──────────────────────────────────────────────────────────────────────────────┘
                                    │
                      connect(endpointKey="github")
                                    ▼
   ResolvedEndpoint ──→ 驱动实例 ──→ PROBE ──→ RESOLVE/VERIFY ──→ 取连接 ──→ AUTH
                                                                              │
                                            SESSION ← 能力清单 ←──────────────┘
                                                │
                                            HANDOFF（mcpServer）
                                                │
                              invoke(sessionId, "fetchPage", {url}) → 结果
```

---

## 2. 启动阶段 A：配置是怎么被读进来的

### 2.1 输入一共有五份，优先级从低到高

| 顺序 | 来源 | 谁读 | 能改什么 |
|---|---|---|---|
| ① | `classpath:mucp-default.yml` | `YamlConfigLoader.loadBase` | 内置目录：连接器/型号/驱动/授权/指纹 |
| ② | `mucp.overlay-config`（可选） | `MucpConfigAdapter.applyFile` | 同上，整份覆盖 |
| ③ | `application.yml` 的 `mucp.*` | `MucpPropertyTree` + `applyRaw` | 同上 + 端点 + 凭证 |
| ④ | `@Bean MucpDriver` | `MucpAutoConfiguration` | 驱动实例（source=spring-bean） |
| ⑤ | `MucpDriverCustomizer` | 用户代码 | 任意目录字段（编程式） |

注意顺序上的两个细节：

- **④ 在 ⑤ 之前**：Bean 驱动先被登记进目录，customizer 才能引用到它（示例里的 `spring-bean-demo` 端点就靠这一点）。
- **① 只读不校验**：`loadBase` 故意不做 `validate`，否则上层还没机会覆盖就先报错了。

### 2.2 Spring 侧的装配顺序

`MucpAutoConfiguration` 上有三个关键声明（下面只保留主干，完整代码见该文件）：

```java
@AutoConfigureAfter({DataSourceAutoConfiguration.class, SqlInitializationAutoConfiguration.class})
@EnableConfigurationProperties(MucpProperties.class)
public class MucpAutoConfiguration {

    @Bean @ConditionalOnMissingBean(RuntimeConfig.class)
    public RuntimeConfig mucpRuntimeConfig(MucpProperties properties, Environment environment,
                                           ObjectProvider<MucpDriver> drivers,
                                           ObjectProvider<MucpDriverCustomizer> customizers) {
        RuntimeConfig config = MucpConfigAdapter.toRuntimeConfig(properties, environment);
        drivers.orderedStream().forEach(driver -> config.getCatalog().addDriver(specOf(driver)));
        customizers.orderedStream().forEach(customizer -> customizer.customize(config));
        return YamlConfigLoader.finish(config);   // 校验 + 解析，全在这里收口
    }

    @Bean @DependsOnDatabaseInitialization
    public DriverRegistry mucpDriverRegistry(RuntimeConfig config, ObjectProvider<MucpDriver> drivers) {
        DefaultDriverRegistry registry = new DefaultDriverRegistry(config, false); // 先不校验
        drivers.orderedStream().forEach(driver -> registry.register(descriptor(driver)));
        registry.validate(config.getCatalog());     // 登记完 Bean 再统一校验
        return registry;
    }
}
```

- `MucpProperties` **只绑两个字段**：`mucp.base-config` 与 `mucp.overlay-config`。
  其余结构（`connectors` / `mucpDrivers` / `endpoints` …）都不走 Bean 绑定。
- `@DependsOnDatabaseInitialization`：示例的审计表由 `schema-h2.sql` 建，必须等数据源初始化完才允许建运行时。

### 2.3 为什么 `mucp.*` 不走 `@ConfigurationProperties`

因为底层驱动字段必须叫 `class`：

```yaml
mucpDrivers:
  - id: web-driver
    class: com.omni.framework.mucp.sample.driver.SampleWebDriver
```

`class` 是 `Object.getClass()`，JavaBean 只读属性，Spring Boot 的绑定器写不进去。于是 starter 换了一条路：

```text
Environment（mucp.* 属性，含 profile / 环境变量 / 命令行）
        │  MucpPropertyTree.collect(env, "mucp")
        ▼
Map 树（与 YAML 解析结果同构）
        │  YamlConfigLoader.applyRaw
        ▼
和文件完全相同的 CatalogLoader 解析逻辑
```

属性名 → Map 的还原规则（`MucpPropertyTree` 的要点）：

| 属性名 | 还原成 |
|---|---|
| `mucp.connectors.web-connector.systems.github.auth` | `Map[connectors][web-connector][systems][github][auth]` |
| `mucp.authStrategies[0].id` | `Map[authStrategies] → List[0] = {id: ...}` |
| `mucp.authStrategies.0.id`（被拆段） | 同上，纯数字段归并成下标 |
| `mucp.fingerprints.ports[1].name` | `Map[fingerprints][ports] → List[1] = {name: ...}` |

> 键名保持原样（`web-connector` 不会变成 `webConnector`），所以 application.yml 与 mucp-default.yml
> 能共用同一套解析器，没有第二套 DSL。

### 2.4 逐字段覆盖长什么样（三个真实例子）

#### 例 1：`github` 的授权被改了两次

```yaml
# ① mucp-default.yml
web-connector:
  systems:
    github: {protocol: https, ports: [443], host: github.com, auth: token-header}
```
```yaml
# ③ application.yml（只写 auth）
connectors:
  web-connector:
    systems:
      github:
        auth: basic
endpoints:
  github:
    system: github
    credential: vault://sample/github
    auth: oauth2-demo      # ← 端点级再覆盖一次
```

合并结果（`GET /mucp/catalog` 实测）：

```json
{"system":"github","protocol":"https","ports":[443],"host":"github.com","auth":"basic","versions":[]}
```

最终生效的 `auth` 却是 `oauth2-demo`——**型号默认 < 上层目录 < 端点显式**，三层都在，只有最后一层生效：

```json
{"key":"github","auth":"oauth2-demo","sources":{"auth":"user", ...}}
```

#### 例 2：`mysql` 的版本段

```yaml
database-connector:
  systems:
    mysql:
      protocol: mysql
      ports: [3306]
      versions:
        - {range: ">=8.0", class: com.mysql.cj.jdbc.Driver}
        - {range: "*",    class: com.mysql.jdbc.Driver}
```

版本段按 `range` **同名覆盖、异名追加**：

| 上层写法 | 结果 |
|---|---|
| 只改 `>=8.0` 的 `class` | 该段被替换，`*` 段保留 |
| 新增 `>=9.0` | 追加一段，原有两段不动 |
| 完全不写 `versions` | 继承内置两段 |

匹配规则：`8.0.36` 命中 `>=8.0`；没写 `version` 时取第一个匹配段；一段都不匹配时回落第一段。

#### 例 3：新增型号不会冲掉别的型号

```yaml
web-connector:
  systems:
    internal-portal: {protocol: http, ports: [7001], auth: form-cookie}
```

`CatalogLoader.mergeInto` 先把它解析成一份**独立 overlay 目录**，再合并进 base。
所以合并后 web 连接器是 17（内置）+ 2（`internal-portal`、`gitlab-selfhosted`）= 19 个型号，
而不是"只剩 internal-portal"。这是 v0 最容易踩的坑（直接 apply 会整段替换）。

#### 例 4：指纹按 `name` 覆盖

```yaml
fingerprints:
  ports:
    - {name: https, port: 443, connector: web-connector, system: generic-https, protocol: https, confidence: 99}
    - {name: sample-intranet-web, portMin: 8100, portMax: 8199, connector: web-connector, protocol: http, confidence: 70}
  unsupported:
    - {port: 6379, hint: "示例：Redis 未建模，且此处覆盖了内置提示（上层同名端口覆盖）"}
```

实测：

```text
GET /mucp/fingerprints?port=443  → {"source":"rule","rule":{"name":"https",...,"confidence":99}}
GET /mucp/fingerprints?port=8105 → {"source":"rule","rule":{"name":"sample-intranet-web",...,"confidence":70}}
GET /mucp/fingerprints?port=6379 → {"unsupported":"示例：Redis 未建模，且此处覆盖了内置提示…","source":"unknown"}
```

### 2.5 `finish` 里的三件事

```java
public static RuntimeConfig finish(RuntimeConfig config) {
    config.refreshAuthStrategies();   // 目录里的 authStrategies → 注册表视图
    config.validate();                // 运行时参数 + 目录完整性（失败即启动失败）
    EndpointResolver.resolveAll(config); // 所有端点一次解析完
    return config;
}
```

到这一步，`RuntimeConfig` 里装的是：

| 字段 | 类型 | 内容 |
|---|---|---|
| `catalog` | `MucpCatalog` | 4 连接器 / 45+ 型号 / 6 驱动 / 5+ 授权 / 指纹 |
| `endpoints` | `Map<String, EndpointConfig>` | 用户写的原始端点（可能只有 2 个字段） |
| `credentials` | `Map<String, CredentialConfig>` | 按 key 的凭证（`hasSecret()` 只回布尔） |
| `resolved` | `Map<String, ResolvedEndpoint>` | **解析后的生效值 + sources** |
| `mock/timeout/ttl/mcpServer/signingSecret` | 标量 | 运行时参数 |

---

## 3. 启动阶段 B：端点解析（逐字段，不猜）

### 3.1 判定顺序

```text
端点显式 > 指纹识别 > 上层目录 > 内置目录 > 连接器默认型号
```

每个字段独立判定，互不牵连：

| 字段 | 顺序 |
|---|---|
| connector | 显式 → 型号归属 → 指纹规则 → 端口索引 → 报错 |
| system | 显式 → 指纹规则 → 端口索引 → 连接器默认型号 |
| protocol | 显式 → URL 的 http(s) → 型号默认 → 指纹规则 |
| host | 显式 host → URL 主机 → 型号默认 host |
| port | 显式 port → URL 端口 → 型号第一个端口 |
| 底层驱动类 | 型号 + version → 版本段 `class`（没版本段则为空，用驱动内置默认） |
| mucpDriver | 显式（必须属于该连接器）→ 连接器默认驱动 |
| auth | 显式 → 型号默认 |
| send | 端点显式 → 型号默认 |

判定结果写进 `ResolvedEndpoint`，每个字段带一个来源：

| sources 值 | 含义 |
|---|---|
| `user` | 端点自己写的 |
| `probe` | 端口索引 / 指纹规则 / URL 拆出来的 |
| `catalog` | 目录（型号、连接器默认、默认驱动）给的 |

### 3.2 逐字段推演：`github`

端点上只有三行：

```yaml
endpoints:
  github:
    system: github
    credential: vault://sample/github
    auth: oauth2-demo
```

| 步 | 字段 | 取值 | 来源 | 为什么 |
|---|---|---|---|---|
| 0 | unsupported 检查 | 无端口，跳过 | — | 没给 port/url |
| 1 | connector | `web-connector` | catalog | `system: github` → `connectorOfSystem` |
| 2 | system | `github` | user | 显式 |
| 3 | protocol | `https` | catalog | 端点没写，型号默认 |
| 4 | host / port | `github.com` / `443` | catalog / catalog | 型号默认 + 第一个端口 |
| 5 | 驱动类 | `null` | — | github 没有版本段 → 驱动内置 `HttpURLConnection` |
| 6 | mucpDriver | `web-driver` | catalog | 连接器默认驱动 |
| 7 | auth | `oauth2-demo` | user | 端点覆盖了型号的 `basic` |
| 8 | homeUrl | `https://github.com` | catalog | 443 是标准端口，不加端口号 |

实测（`GET /mucp/endpoints`）：

```json
{"key":"github","connector":"web-connector","system":"github","protocol":"https","host":"github.com",
 "port":443,"version":null,"auth":"oauth2-demo","mucpDriver":"web-driver","driverClass":null,
 "credential":"vault://sample/github",
 "sources":{"connector":"catalog","system":"user","protocol":"catalog","host":"catalog",
            "port":"catalog","mucpDriver":"catalog","auth":"user"}}
```

### 3.3 八个端点的解析结果（真实数据）

| 端点 | connector | system | host:port | 驱动类 | mucpDriver | auth |
|---|---|---|---|---|---|---|
| `github` | web | github | github.com:443 | 内置 | web-driver | oauth2-demo |
| `internal-portal` | web | internal-portal | portal.corp.internal:7001 | 内置 | web-driver | form-cookie |
| `mysql_local` | database | mysql | 127.0.0.1:3306 | `com.mysql.cj.jdbc.Driver` | database-driver | password |
| `oracle_erp` | database | oracle | 10.0.0.21:1521 | `oracle.jdbc.OracleDriver` | **sample-db-driver** | password |
| `pg_report` | database | postgresql | 10.0.0.22:5432 | `org.postgresql.Driver` | database-driver | password |
| `ssh_local` | ssh | linux | 127.0.0.1:22 | 内置（JSch） | ssh-driver | password |
| `mail_163` | mail | mail-163 | imap.163.com:993 | 内置（jakarta.mail） | mail-driver | imap-password |
| `spring-bean-demo` | web | **jenkins** | bean.corp.internal:8080 | 内置 | spring-bean-web-driver | form-cookie |

### 3.4 两个值得注意的推演

#### 只给 URL：`pg_report`

```yaml
pg_report:
  url: jdbc:postgresql://10.0.0.22:5432/report
```

```json
{"connector":"database-connector","system":"postgresql","protocol":"postgresql",
 "host":"10.0.0.22","port":5432,"driverClass":"org.postgresql.Driver",
 "sources":{"connector":"probe","system":"probe","protocol":"catalog","host":"probe","port":"probe"}}
```

`UrlParts.parse` 拆出 `postgresql / 10.0.0.22 / 5432` → 端口索引命中 `database-connector/postgresql`
→ connector 与 system 都是 `probe`；协议与驱动类仍来自目录。

#### 只给端口：`spring-bean-demo` 得到 `jenkins`

```yaml
spring-bean-demo:
  connector: web-connector
  host: bean.corp.internal
  port: 8080
  mucpDriver: spring-bean-web-driver
```

`8080` 在目录里属于 `web-connector/jenkins`，于是 `system=jenkins`（source=probe）。
这不是 bug，是"端口能确定型号"的正常行为。**想用自己的型号名，就把 `system` 写出来**；
这个端点只是演示"Bean 驱动 + 显式端口"，型号落在 jenkins 上并不影响连接。

---

## 4. 启动阶段 C：驱动注册表（谁实例化了谁）

### 4.1 装配顺序

```text
① ServiceLoader 扫描 META-INF/services/...MucpDriver
      └─ 4 个内置驱动：web-driver / database-driver / ssh-driver / mail-driver
         （类上必须有 @MucpDriverBinding(id, connector)，否则直接报错）

② 遍历目录 mucpDrivers，按 id 覆盖：
      ├─ 同 id + 同 class  → 只更新元数据（default / options），日志 "driver overridden"
      ├─ 同 id + 不同 class → 反射实例化新实现，日志 "driver loaded"
      └─ source=spring-bean → 跳过（实例由容器提供）

③ starter 注册 Bean 驱动实例（source=spring-bean），复用注解里的 id / connector

④ validate：id 唯一、class 唯一、connector 存在、每个连接器最多一个默认驱动
```

### 4.2 示例应用的真实启动日志

```text
driver loaded     id=web-driver      source=classpath className=...SampleWebDriver         connector=web-connector
driver overridden id=database-driver connector=database-connector default=true
driver overridden id=ssh-driver      connector=ssh-connector      default=true
driver overridden id=mail-driver     connector=mail-connector     default=true
driver loaded     id=sample-db-driver source=classpath className=...SampleDbDriver         connector=database-connector
driver bound connector=web-connector      drivers=2 default=explicit
driver bound connector=database-connector drivers=2 default=explicit
driver bound connector=ssh-connector      drivers=1 default=explicit
driver bound connector=mail-connector     drivers=1 default=explicit
```

对应 `GET /mucp/drivers` 的六条记录：

| id | connector | class | source | default |
|---|---|---|---|---|
| `web-driver` | web | `SampleWebDriver` | classpath | true |
| `database-driver` | database | `BuiltinDatabaseDriver` | builtin | true |
| `ssh-driver` | ssh | `BuiltinSshDriver` | builtin | true |
| `mail-driver` | mail | `BuiltinMailDriver` | builtin | true |
| `sample-db-driver` | database | `SampleDbDriver` | classpath | false |
| `spring-bean-web-driver` | web | `SpringBeanWebDriver` | spring-bean | false |

### 4.3 新增的一条硬校验

配置只能改实现，不能改身份。反射实例化后立刻比对注解：

```java
MucpDriverBinding binding = driver.getClass().getAnnotation(MucpDriverBinding.class);
if (binding == null) { throw ... "未使用 @MucpDriverBinding 声明 id 与 connector"; }
if (!binding.id().equals(spec.getId()) || !binding.connector().equals(spec.getConnectorId())) {
    throw ... "驱动的身份与配置不一致：配置 id=… connector=…，注解 id=… connector=…";
}
```

所以下面这种写法会**启动失败**（而不是悄悄把驱动改个名）：

```yaml
mucpDrivers:
  - {id: another-name, connector: web-connector, class: ...SampleWebDriver}   # 注解里是 web-driver
```

---

## 5. 运行阶段 D：`connect` 的六步

入口只有一行：

```java
ConnectRequest request = new ConnectRequest();
request.setEndpointKey("github");       // 或 setEndpoint + setPort（adhoc）
MucpResult result = runtime.connect(request);
```

`DefaultMucpRuntime.connect` 的步骤与对象流转：

| 步 | 动作 | 手里拿到什么 | 失败码 |
|---|---|---|---|
| D0 | `resolveTarget` | 端点 key → `ResolvedEndpoint`；无 key → 就地 adhoc 解析 | `MUCP_EP_NOT_REACHABLE` |
| D1 | 取驱动实例 | `DriverDescriptor.getDriver()` | `MUCP_CONNECTOR_NOT_FOUND` |
| D2 | PROBE | `SystemDescriptor`（systemType / protocol / banner / confidence） | `MUCP_EP_NOT_REACHABLE` |
| D3 | RESOLVE + VERIFY | `ConnectorManifest`，清单与签名校验 | `MUCP_CONNECTOR_INTEGRITY_FAILED` |
| D4 | CONNECT | `Connection`（`ManagedConnection` 包原生句柄） | `MUCP_CONNECTOR_NOT_FOUND` |
| D5 | AUTH | `AuthResult`（tokenRef，不含凭证） | `MUCP_AUTH_REQUIRED` / `MUCP_AUTH_FAILED` |
| D6 | 会话 + 移交 | `MucpSession`、`CapabilityHandoff` | `MUCP_SESSION_EXPIRED` |

### D0 端点 → `ResolvedEndpoint`

```java
ResolvedEndpoint resolved = config.resolved("github");
// connector=web-connector system=github protocol=https host=github.com port=443
// mucpDriver=web-driver auth=oauth2-demo driverClass=null
Endpoint endpoint = Endpoint.of(resolved.getHost(), resolved.getPort());
```

没有 endpointKey 时（直接给 host/port）：

```java
EndpointResolver.resolve("adhoc", adhoc, catalog);
```

adhoc 也走同一套规则：端口 22 → `ssh-connector/linux`，端口 3306 → `database-connector/mysql`，
端口 6379 → 直接报"识别为未支持服务：Redis（MUCP v1 未建模）"。

### D1 驱动实例

```java
DriverDescriptor driverDescriptor = driverRegistry.descriptor(resolved.getMucpDriverId());
MucpDriver driver = driverDescriptor.getDriver();
```

这里**不再做任何选择**：选谁在启动阶段已经算完（`resolved.mucpDriver`），运行期只按 id 取。

### D2 PROBE

```java
SystemDescriptor descriptor = probeEngine.probe(endpoint, "web-connector", connectorConfig);
```

- `preferredConnector` 已确定 → 只让 `web-connector` 探测。
- 连接器内部：mock 时直接返回

  ```text
  systemType=web  protocol=https  confidence=90  banner=HTTP/1.1 200 OK (mock)
  ```
- 真实模式（`mock=false`）当前实现：

  | 连接器 | 探测动作 | banner 示例 |
  |---|---|---|
  | Web | 真发一次 `GET homeUrl` | `HTTP 200 server=nginx` |
  | 邮件 | 真建一次 TCP 连接 | `IMAP4rev1 (tcp probe)` |
  | 数据库 / SSH | 只给协议标签（协议级握手留待后续版本） | `MySQL wire handshake` / `SSH-2.0 (tcp probe)` |

  > 探测只影响"这是哪类系统"的置信度展示；**真正建立连接与执行能力不看探测结果**，
  > 所以数据库 / SSH 的标签式探测不影响 `query` / `exec` 的真实可用性。

### D3 RESOLVE + VERIFY

```java
ConnectorManifest manifest = connectorResolver.resolve(descriptor); // 能力清单（不含驱动信息）
IntegrityVerifier.validate(manifest);                               // 清单字段完整性
IntegrityVerifier.verify(driverDescriptor, config.getSigningSecret()); // 驱动签名
```

清单与驱动是两件事：**清单只说"能干什么"，驱动信息（类名/来源/哈希）永远不进清单。**

### D4 CONNECT：驱动怎么把连接开出来

```java
Connection connection = driver.getConnection(endpoint, connectorConfig);
```

`AbstractDriver.getConnection` 内部只有三步：

```text
load()            → 决定底层驱动类
                   ① 型号版本段给的 driverClass（ConnectorConfig.option）
                   ② 目录 options.driverClass
                   ③ databaseType 映射（mysql→com.mysql.cj.jdbc.Driver …）
                   ④ 子类默认（Web→HttpURLConnection / SSH→JSch / Mail→jakarta.mail.Session）
openConnection()  → 建立原生连接，塞进 ManagedConnection
                    mock=true：假句柄（"mock-web-cookie-session"）
                    真实：CookieManager / JSch Session / DriverManager.getConnection / IMAP Store
```

实际拿到的是 `ManagedConnection`，原生对象只在驱动/连接器内部可见，Agent 只能拿到 `Connection` 接口。

### D5 AUTH：策略优先，驱动兜底

```java
AuthResult authResult = authBroker.authenticate(driver, connection, resolved.getCredentialRef(), connectorConfig);
```

```text
credentialRef "vault://sample/github"
      │ ConfigCredentialVault.resolve：取最后一段作为 key → credentials.github
      ▼
Credential{ref, type=TOKEN, username, secret}
      │
      ├─ config.getAuthStrategy() != null → 策略.authenticate(...)     ← 优先
      └─ 否则 → driver.authenticate(...)                               ← 驱动原生
      ▼
AuthResult{success, authScheme, tokenRef, expiresAt}   // 只有 tokenRef，绝不回传凭证
```

- `github` 的 auth 是 `oauth2-demo`（配置里用 `class` 反射注册的策略），所以走策略分支，
  实测 `tokenRef=tokenref://oauth2-demo/conn_9fed…`。
- mock 模式下若凭证 secret 为空，`DefaultAuthBroker` 会临时补一个假 secret，便于跑通流程；
  `mock=false` 时直接抛 `MUCP_AUTH_REQUIRED`。

### D6 能力、会话、移交

```java
CapabilityHint hint = connector.describeCapabilities(connection);   // [fetchPage, listApi, ...]
MucpSession session = sessionManager.create(descriptor, authResult, endpoint,
        resolved.getCredentialRef(), connection.id());              // sess_xxx + TTL
connections.put(session.getSessionId(), connection);                // 会话 ↔ 连接
driverBySession.put(session.getSessionId(), driverDescriptor.getId());
CapabilityHandoff handoff = handoffBridge.handoff(session, hint);   // mcp://.../sess_xxx
```

真实的 `connect` 返回（`POST /mucp/connect?key=github`）：

```json
{"connector":"web-connector","system":"github","protocol":"https",
 "mucpDriver":"web-driver","driverClass":null,"auth":"oauth2-demo",
 "tokenRef":"tokenref://oauth2-demo/conn_9fed948f4ab444ac82f9091476c59705",
 "sessionId":"sess_05bc043db2e0442d96b7b730e015cb7a-658a454990c759",
 "mcpServer":"mcp://mucp/local/sess_05bc043db2e0442d96b7b730e015cb7a-658a454990c759",
 "capabilities":["fetchPage","listApi","inspectParams","upload","download"]}
```

`MucpResult.trace` 里按顺序记录：请求 → 解析结果 → 探测描述 → 清单解析消息 → 会话消息 → 移交消息。

---

## 6. 运行阶段 E：`invoke` 数据面

```java
CapabilityInvocation invocation = runtime.invoke(sessionId, "fetchPage", params);
```

```text
sessionManager.get(sessionId)          → 校验存在 + TTL（过期即 MUCP_SESSION_EXPIRED）
connections.get(sessionId)             → 连接必须 isOpen
connection.connectorType()             → 找到连接器（web-connector）
connector.invoke(connection, ...)      → 执行能力
```

`WebConnector.invoke("fetchPage")` 的两个分支：

| 模式 | 行为 |
|---|---|
| `mock=true` | 返回固定 HTML 预览与 `status=200`，不联网 |
| `mock=false` | `HttpURLConnection GET`，沿用 D4 阶段建立的 `CookieManager`（登录态在） |

实测返回：

```json
{"sessionId":"sess_05bc…","connectorId":"web-connector","capability":"fetchPage","success":true,
 "data":{"url":"https://github.com/dashboard","status":200,"contentType":"text/html; charset=UTF-8",
         "bodyPreview":"<html>…Authenticated session active…</html>","bytes":2048,"mock":true}}
```

数据库 / SSH / 邮件同理：`query`（JDBC）、`exec`（JSch）、`listMessages`（IMAP）。

---

## 7. 运行阶段 F：关闭

```java
runtime.close(sessionId);   // 或 closeAll()
```

```text
connections.remove(sessionId)
driver.close(connection)    → detachNativeHandle() + markClosed()
                              CookieManager / JSch Session / JDBC Connection / Store 在这里释放
sessionManager.close(sessionId)
closeAll() 额外关闭 download 驱动的 URLClassLoader
```

CLI 跑完会打印 `汇总: 成功 4 / 4，失败 0，活动会话已全部回收`。

---

## 8. 端到端示例一：`github`（三层授权覆盖 + 自定义策略）

**配置**（application.yml，只写差异）：

```yaml
mucp:
  connectors:
    web-connector:
      systems:
        github: {auth: basic}
  authStrategies:
    - id: oauth2-demo
      class: com.omni.framework.mucp.sample.auth.OAuth2DemoStrategy
  endpoints:
    github: {system: github, credential: vault://sample/github, auth: oauth2-demo}
  credentials:
    github: {type: TOKEN, username: demo-user, secret: "${MUCP_GITHUB_TOKEN:}"}
```

**链路**：

```text
启动：catalog.github.auth = token-header → 上层改 basic → 端点再改 oauth2-demo
      authStrategies 反射 new OAuth2DemoStrategy() 注册进 AuthStrategyRegistry
      EndpointResolver：connector=web-connector(catalog) host=github.com(catalog) port=443(catalog)
                        mucpDriver=web-driver(catalog) auth=oauth2-demo(user)

请求：connect("github") → web-driver → PROBE(https, 90) → 清单 5 项 → 签名 OK
                        → CookieManager 连接 → OAuth2DemoStrategy → tokenRef
                        → session + handoff
```

**结果**：`auth=oauth2-demo`、`tokenRef=tokenref://oauth2-demo/conn_...`、能力 5 个。

---

## 9. 端到端示例二：`mysql_local`（版本 → 驱动类）

```yaml
endpoints:
  mysql_local:
    system: mysql
    version: 8.0.36
    host: 127.0.0.1
    credential: vault://sample/mysql
```

```text
解析：connector=database-connector(catalog，由 system 反查)
      protocol=mysql(catalog) host=127.0.0.1(user) port=3306(catalog)
      band("8.0.36") → ">=8.0" → driverClass=com.mysql.cj.jdbc.Driver
      mucpDriver=database-driver(catalog) auth=password(catalog)

连接：BuiltinDatabaseDriver.load() → Class.forName("com.mysql.cj.jdbc.Driver")
      openConnection → DriverManager.getConnection("jdbc:mysql://127.0.0.1:3306/...")
授权：password 策略 → AuthResult(sessionref/password)
```

改一行 `version: 5.7.44`，选中的类就变成 `com.mysql.jdbc.Driver`——**只有这一处会变**，
驱动 id、连接器、端点 key 全都不动。

---

## 10. 端到端示例三：`oracle_erp`（端点指定驱动）

```yaml
endpoints:
  oracle_erp:
    system: oracle
    version: 19.3.0
    host: 10.0.0.21
    mucpDriver: sample-db-driver     # 显式指定，必须属于 database-connector
    credential: vault://sample/oracle
```

```text
解析：driverClass=oracle.jdbc.OracleDriver（"19.3.0" 命中 ">=12"）
      mucpDriver=sample-db-driver(user)
连接：sample-db-driver（SampleDbDriver extends BuiltinDatabaseDriver）
```

`sources` 里 `mucpDriver=user`，其余字段仍是 `catalog`/`user`——**逐字段**的直观体现：

```json
{"key":"oracle_erp","auth":"password","mucpDriver":"sample-db-driver",
 "driverClass":"oracle.jdbc.OracleDriver",
 "sources":{"connector":"catalog","system":"user","protocol":"catalog","host":"user",
            "port":"catalog","mucpDriver":"user","auth":"catalog"}}
```

---

## 11. 端到端示例四：`spring-bean-demo`（Bean 驱动）

```java
@MucpDriverBinding(id = SpringBeanWebDriver.ID, connector = "web-connector")
public class SpringBeanWebDriver extends BuiltinWebDriver { ... }

@Bean
public SpringBeanWebDriver springBeanWebDriver() { return new SpringBeanWebDriver(); }
```

```yaml
endpoints:
  spring-bean-demo:
    connector: web-connector
    host: bean.corp.internal
    port: 8080
    mucpDriver: spring-bean-web-driver
    credential: vault://sample/portal
```

```text
启动：Bean 实例 → starter 读注解 → 目录加一条 source=spring-bean 的驱动 → 端点才能引用
      DefaultDriverRegistry 构造时跳过 spring-bean（不反射），由 starter 注册真实实例
请求：connect("spring-bean-demo") → driver=spring-bean-web-driver → system=jenkins（8080 端口索引）
```

真实日志：

```text
auth strategy bound driver=spring-bean-web-driver strategy=form-cookie
mucp connect done … connector=web-connector driver=spring-bean-web-driver system=jenkins
```

---

## 12. 纯 Java / CLI 路径（没有 Spring）

`Main` 走同一套三段式，只是上层数据来自代码：

```java
RuntimeConfig config = YamlConfigLoader.loadBase("classpath:mucp-default.yml");
YamlConfigLoader.applyRaw(config, demoOverlay());   // 四个端点 + 凭证，等价于 application.yml
YamlConfigLoader.finish(config);                    // 校验 + 解析
MucpRuntime runtime = MucpRuntime.create(config);   // 自建两张注册表
```

实测输出（`java -jar mucp/target/mucp-1.0.0-exec.jar --brief`）：

```text
[1/4] github  web-connector/github  github.com:443  protocol=https  driver=web-driver
  RESOLVED  driverClass=(驱动内置默认)  auth=token-header
            sources={connector=user, system=user, protocol=catalog, host=catalog, port=catalog, mucpDriver=catalog, auth=catalog}
[2/4] mysql_demo  database-connector/mysql  127.0.0.1:3306  protocol=mysql  driver=database-driver
  RESOLVED  driverClass=com.mysql.cj.jdbc.Driver  auth=password
            sources={connector=user, system=user, protocol=catalog, host=user, port=catalog, mucpDriver=catalog, auth=catalog}
[3/4] ssh_demo  ssh-connector/linux  127.0.0.1:22  protocol=ssh  driver=ssh-driver
[4/4] mail_demo  mail-connector/mail-163  imap.163.com:993  protocol=imaps  driver=mail-driver
 汇总: 成功 4 / 4，失败 0，活动会话已全部回收
```

与 Spring 路径的差别只有"上层数据从哪来"，`CatalogLoader` / `EndpointResolver` / `DefaultDriverRegistry` 完全同一套。

---

## 13. 失败路径速查（都在启动期或请求入口）

| 阶段 | 触发条件 | 错误码 / 异常 | 消息示例 |
|---|---|---|---|
| 装载 | `classpath:mucp-default.yml` 不存在 | `IllegalStateException` | 内置配置不存在: mucp-default.yml |
| 装载 | `overlay-config` 文件不存在 | `IllegalStateException` | mucp.overlay-config 不存在: file:… |
| 校验 | 连接器 `default` 型号不存在 | `MUCP_CONNECTOR_NOT_FOUND` | 连接器的默认型号不存在: xxx |
| 校验 | 型号没有 `protocol` | `MUCP_PROTOCOL_UNKNOWN` | 型号 database-connector/mysql 未指定 protocol |
| 校验 | 版本段缺 `class` | `MUCP_CONNECTOR_NOT_FOUND` | 版本段 >=8.0 未指定 class |
| 校验 | 驱动没写 `connector` | `MUCP_CONNECTOR_NOT_FOUND` | 驱动 xxx 未绑定连接器 |
| 校验 | 驱动 id / 类名重复 | `MUCP_CONNECTOR_NOT_FOUND` | 驱动类名重复 |
| 驱动 | 类上没有 `@MucpDriverBinding` | `MUCP_CONNECTOR_NOT_FOUND` | 未使用 @MucpDriverBinding 声明 id 与 connector |
| 驱动 | 注解与配置身份不一致 | `MUCP_CONNECTOR_NOT_FOUND` | 驱动的身份与配置不一致：配置 id=… 注解 id=… |
| 驱动 | `source` 不认识 | `MUCP_CONNECTOR_NOT_FOUND` | 未知驱动来源: xxx（支持 builtin/classpath/download） |
| 驱动 | download 缺 `sha256` / `signature` | `MUCP_CONNECTOR_INTEGRITY_FAILED` | download 驱动必须声明 sha256 与 signature |
| 驱动 | 签名或 jar 摘要不匹配 | `MUCP_CONNECTOR_INTEGRITY_FAILED` | 驱动描述签名校验失败 |
| 解析 | 端口命中 `unsupported` 且没写型号 | `MUCP_CONNECTOR_NOT_FOUND` | 端口 6379 识别为未支持服务：Redis… |
| 解析 | 无法判定连接器 | `MUCP_CONNECTOR_NOT_FOUND` | 无法判定连接器：请指定 connector 或 system |
| 解析 | 缺 host / port、端口越界 | `MUCP_EP_NOT_REACHABLE` | 端点 xxx 缺少 host |
| 解析 | 指定驱动不存在 / 不属于该连接器 | `MUCP_CONNECTOR_NOT_FOUND` | MUCP 驱动 xxx 绑定的是 …，不能用于 … |
| connect | 驱动未注册 | `MUCP_CONNECTOR_NOT_FOUND` | 驱动未注册: xxx |
| connect | 授权策略未注册 | `MUCP_AUTH_REQUIRED` | 授权策略未注册: xxx |
| connect | 真实模式下凭证为空/认证失败 | `MUCP_AUTH_REQUIRED` / `MUCP_AUTH_FAILED` | 凭证引用 … 尚未填写真实凭证 |
| invoke | 会话过期 / 连接已关闭 | `MUCP_SESSION_EXPIRED` | 会话已过期 / 连接不存在或已关闭 |

---

## 14. 类与职责清单

| 类 | 创建时机 | 职责 |
|---|---|---|
| `MucpAutoConfiguration` | 容器启动 | 装配顺序：配置 → 驱动 → 运行时 |
| `MucpProperties` | 绑定阶段 | 只装 `base-config` / `overlay-config` |
| `MucpPropertyTree` | 配置装配 | `mucp.*` → Map 树 |
| `MucpConfigAdapter` | `mucpRuntimeConfig` | 三层装载，不校验 |
| `YamlConfigLoader` | 静态工具 | `loadBase` / `applyRaw` / `finish` |
| `CatalogLoader` | 解析 YAML | YAML → `MucpCatalog`，`mergeInto` 做 overlay |
| `MucpCatalog` | 装载 | 连接器 / 型号 / 驱动 / 授权 / 指纹 / 端口索引 |
| `RuntimeConfig` | 装载 | 目录 + 端点 + 凭证 + `resolved` 快照 |
| `EndpointResolver` | `finish` | 逐字段解析 + 记录 sources |
| `ResolvedEndpoint` | 解析 | connect 唯一消费的"生效值" |
| `DefaultDriverRegistry` | 启动 | 扫描 / 覆盖 / 注册 / 校验驱动 |
| `DriverDescriptor` | 驱动注册 | id + connector + class + source + 实例 |
| `DefaultProbeEngine` | 运行 | 调连接器 `probe` 确认协议 |
| `ConnectorResolver` / `IntegrityVerifier` | 运行 | 清单解析与校验 |
| `DefaultAuthBroker` / `ConfigCredentialVault` | 运行 | 凭证解析与授权编排 |
| `DefaultAuthStrategyRegistry` | 启动 | 5 个内置策略 + 反射/注册 Bean 的策略 |
| `DefaultSessionManager` | 运行 | 会话创建、TTL、回收 |
| `DefaultHandoffBridge` | 运行 | 能力入口绑定会话 |
| `DefaultMucpRuntime` | 启动 | 六阶段编排 + 数据面 `invoke` |

---

## 15. 怎么自己复现这篇文档

```bash
# 1) 全量测试（83 个：核心 67 + 示例 16）
mvn -o test

# 2) 纯 Java：内置目录 + 演示端点
mvn -o package -DskipTests
java -jar mucp/target/mucp-1.0.0-exec.jar --brief

# 3) Spring Boot 示例（默认 H2；mock 由 application.yml 决定，集成测试固定 mock=true）
mvn -pl mucp-spring-boot-sample spring-boot:run

# 4) 对着接口看"配置 → 生效值"
curl http://127.0.0.1:28080/mucp/catalog
curl http://127.0.0.1:28080/mucp/endpoints
curl http://127.0.0.1:28080/mucp/drivers
curl "http://127.0.0.1:28080/mucp/fingerprints?port=443"
curl -X POST "http://127.0.0.1:28080/mucp/connect?key=github"
curl -X POST "http://127.0.0.1:28080/mucp/invoke/github?capability=fetchPage&url=https://github.com/dashboard"
curl http://127.0.0.1:28080/mucp/audit

# 5) 演示页：密码显示/修改、探测、识别后建连与通用调用
curl -X POST -d "scenario=web-basic&password=my-own-secret" http://127.0.0.1:28080/mucp/demo/password
curl http://127.0.0.1:28080/mucp/probe/targets
curl -X POST -d "address=db4free.net:3306" http://127.0.0.1:28080/mucp/probe
curl -X POST -d "address=test.rebex.net:993&username=demo&password=password&params=mail.ssl.trust=*" \
  http://127.0.0.1:28080/mucp/probe/connect
curl -X POST -d "sessionId=<上一步返回>&capability=query&sql=SELECT+1" \
  http://127.0.0.1:28080/mucp/probe/invoke
```

想看真实协议交互，把 `application.yml` 里的 `mucp.runtime.mock` 改成 `false`，
并为对应 `credentials.<key>.secret` 提供真实值。

## 16. 演示页的探测为什么不会把"连不通"说成识别成功

`POST /mucp/probe` 的顺序是：**地址拆分 → 目录解析（RESOLVE）→ TCP 可达性 → 指纹探测（PROBE）→ 合并事实 → 生成依据**。

关键点在 TCP 可达性这一步。探测器里的连接器自述（如 `DatabaseConnector.probe`）在非 mock 模式下也会给出
"这是 MySQL wire"的结论，但它只是自述、不代表对端真的在；所以服务层先做一次带超时的 TCP connect：

```json
{
  "address": "127.0.0.1:3306",
  "reachable": false,
  "success": false,
  "canConnect": false,
  "known": true,
  "system": "mysql",
  "auth": "password",
  "error": "连不通：127.0.0.1:3306 无法建立 TCP 连接（ConnectException）",
  "basis": [
    "端口 3306 命中指纹规则 mysql：connector=database-connector，system=mysql，confidence=95",
    "目录 connectors.database-connector.systems.mysql：protocol=mysql，auth=password，mucpDriver=database-driver",
    "TCP 127.0.0.1:3306 连不通；系统信息仅来自目录推测，不代表已建立连接"
  ]
}
```

也就是说：**目录可以给"像谁"，只有连通 + 指纹证据才能给"就是谁"**。
未知端口（如 23456）在 RESOLVE 就失败，页面统一显示「未知系统」并给出错误原因；
未建模端口（如 6379）则读 `fingerprints.unsupported` 的明确提示。
识别成功后 `POST /mucp/probe/connect` 会**重新探测一次**，避免页面传回被篡改的结论，
凭证只活到建连结束；随后 `POST /mucp/probe/invoke` 用 sessionId + 任意 capability + 任意业务参数调用。

### 公共目标、原始指纹字符串与可测试凭证

`GET /mucp/probe/targets` 下发的目标**全部是公开可达地址**，不再有 `127.0.0.1:*` 这种只在本机能测的项：
Web 有 GitHub / Gitee / httpbin Basic；数据库有 `db4free.net:3306`（MariaDB 11.8.9）、
`mysql.sqlpub.com:3306`（MySQL 8.0.41）、`sql11.freemysqlhosting.net:3306`（MySQL 5.5），
三个都实测抓到了 MySQL 握手版本串；SSH / 邮箱有 `test.rebex.net:22` / `:993`。
每项带 `credentialHint`、`username` / `password`（公开演示账号）与可选 `params`。

探测响应新增 `fingerprint.raw` / `rawBanners` / 顶层 `rawFingerprint`：这是探测器**实际看到的横幅与响应头原文**，
按探测器逐段拆开，不解析、不翻译、不重排；页面 `fpRaw` 框原样高亮展示，例如
`banner=SSH-2.0-RebexSSH_8.0.9820`、`banner=V 11.8.9-MariaDB-log ... mysql_native_password`、
`http.status=200 server=github.com`。`basis` 按 ①–⑩ 编号，覆盖地址、端口规则、原始指纹、
服务规则、探测器结论、置信度阈值（≥70 改判 / 30–69 只补版本）、目录字段、生效来源、已知系统校验与认证方式。

公共目标自带的可选连接参数通过 `POST /mucp/probe/connect` 的 `params` 传入（`key=value&key=value`），
服务端先写进 `MucpUrl`，再走完整解析与建连。REBEX 的 IMAPS 993 使用自签证书，
目标自带 `mail.ssl.trust=*`：LIVE 实测带该参数时 `demo/password` 可读取 Inbox，不带则认证失败。

演示页顶部用页面级 Tab 切换八个板块（指纹识别 / 场景测试 / 是什么 / 运行流程 / 如何接入 / 接口返回 / 在线试跑 / 能力对照），一次只显示一个，结果区高度与左右栏宽度都固定。

每个板块把「探测结果」与「执行结果」拆成独立框：指纹页是 `fpProbeResp` / `fpExecResp`，
场景页是 `demoProbeResp` / `demoExecResp`。探测给出的端口规则、目录字段、可达性与认证依据
不会被后续建连/调用的返回覆盖；两个框都是固定高度、内部滚动、长内容折行。

场景测试页下发八个场景：Web 五种授权策略（Basic / Token / Form-Cookie / API Key / OAuth2 密码模式，
指向应用内 `/demo-site/*` 真实端点）、H2 内存库 JDBC、REBEX 公共 SSH 22 与 IMAPS 993。
`DemoScenarioService` 通过 `WebServerInitializedEvent` 取容器实际绑定端口来生成演示站点地址，
所以 `RANDOM_PORT` 集成测试（此时 `server.port=0`）也能正确访问 `/demo-site/*`。
LIVE 模式（`mucp.runtime.mock=false`）下八个场景已实测认证成功。

页面的判定顺序对应这条链路：demo 页的场景凭证与指纹页独立，指纹页只有在 `canConnect=true`
（TCP 可达 + 已知系统 + 解析成功）时才启用凭证输入与「建立连接」，否则区域置灰并说明原因；
连接成功后才启用能力选择与调用区。所有结果区是固定高度容器，内部滚动，返回内容变化不会推动页面布局。
