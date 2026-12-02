# MUCP v1 配置与驱动模型（正式）

> 这份文档描述 MUCP 1.0.0 的**唯一**一套配置模型。任何"旧写法"都不再兼容。
>
> 真实示例永远以这两个文件为准：
>
> - 内置目录：`mucp/src/main/resources/mucp-default.yml`
> - 上层应用配置：`mucp-spring-boot-sample/src/main/resources/application.yml`

## 1. 两个概念，别的都不用记

| 概念 | 回答的问题 | 身份 | 能否带版本 |
|---|---|---|---|
| **连接器（connector）** | 能连哪一类系统 | `id`，如 `database-connector` | 否 |
| **型号（system）** | 具体是哪个系统 | 连接器下的 `key`，如 `mysql` | 否（但可带版本段） |
| **MUCP 驱动（`mucpDrivers[]`）** | 谁负责开连接 | `id` + `class`，都全局唯一 | **否** |
| **版本段（`versions[]`）** | 某个版本用哪个底层驱动类 | `range` → `class` | 是 |

一句话：**连接器装型号，型号按版本段指向底层驱动类名；MUCP 驱动在定义时绑死所属连接器，只负责"类加载 + 取连接 + 授权"。**

```
database-connector
  └── mysql                protocol=mysql  ports=[3306]  auth=password
        ├── ">=8.0"  → com.mysql.cj.jdbc.Driver
        └── "*"      → com.mysql.jdbc.Driver
  └── oracle               protocol=oracle ports=[1521] auth=password
        ├── ">=12"   → oracle.jdbc.OracleDriver
        └── "*"      → oracle.jdbc.driver.OracleDriver

mucpDrivers:
  - id: database-driver    connector: database-connector
    class: ...BuiltinDatabaseDriver   default: true
```

型号里的 `class` 是**底层驱动类名**（JDBC 驱动、协议实现）；`mucpDrivers[].class` 是 **MUCP 驱动实现类**。两者不同层，不要混。

## 2. 四层加载，一层比一层高

```text
① 代码侧声明（@MucpDriverBinding + META-INF/services）
② classpath:mucp-default.yml          ← 内置目录：四大类 + 45 个型号 + 指纹 + 授权策略
③ mucp.overlay-config（可选文件）
④ application.yml 里的 mucp.*（同一份 schema）
⑤ MucpDriverCustomizer / 自定义 Bean  ← 编程式覆盖
```

- ②③④ 都由**同一个解析器**（`CatalogLoader` / `YamlConfigLoader#applyRaw`）处理，所以 application.yml 里的写法和内置目录完全一致，没有第二套 DSL。
- Spring Boot 下 ④ 不是"属性绑定"，而是把 `mucp.*` 的原始属性树还原成 Map 再走同一个解析器 —— 因为底层驱动字段必须叫 `class`，而 JavaBean 的 `class` 属性只读，绑定器写不进去。
- 覆盖是**逐字段**的：上层写什么覆盖什么，没写的继承下层；数组按 id / key / name 合并，不是整体替换。
- 属性源的先后顺序由 Spring 决定（环境变量 > profile > application.yml），后到的高优先级值先写入，低优先级不覆盖。

## 3. Schema

### 3.1 连接器与型号

```yaml
connectors:
  <connector-id>:
    default: <system-key>          # 只写 connector 时用哪个型号
    systems:
      <system-key>:
        protocol: http             # 线路协议（必填）
        ports: [80]                # 标准端口，第一个是默认端口
        host: github.com           # 默认地址（可省略，省略则端点必须给 host）
        auth: form-cookie          # 默认授权策略 id
        subsystem: sftp            # 可选，交给驱动/连接器的子能力
        send:                      # 仅邮件：发信侧
          protocol: smtps
          host: smtp.163.com
          port: 465
        versions:                  # 版本段 → 底层驱动类名（数据库必写）
          - range: ">=8.0"
            class: com.mysql.cj.jdbc.Driver
            jar: mysql-connector-j
          - range: "*"
            class: com.mysql.jdbc.Driver
```

版本段规则：

- `range` 支持 `>=8.0`、`<9.0`、`=5.7`、`>=2012`，可空格组合（`>=8.0 <9.0`），`*` 表示兜底。
- 按点分段比较，`8.0.36` 与 `8.0` 视为同段；非数字后缀忽略。
- **没写版本视为未知**，取第一个匹配段（因此把新版本段写前面）。
- 一段都不匹配时回落第一段 —— 版本是提示，不是选择障碍。

### 3.2 MUCP 驱动

```yaml
mucpDrivers:
  - id: database-driver
    connector: database-connector   # 定义时绑死，端点不能挪用到别的连接器
    class: com.omni.framework.mucp.driver.builtin.BuiltinDatabaseDriver
    source: builtin                 # builtin / classpath / download（spring-bean 由容器注入）
    default: true                   # 每个连接器最多一个默认驱动
    options:                        # 自由键值，驱动自己解释
      driverClass: com.mysql.cj.jdbc.Driver
    # download 才需要：
    # location: "https://example.com/driver.jar"
    # sha256: "<jar 的 SHA-256>"
    # signature: "<描述内容的 HMAC-SHA256>"
```

代码侧必须同时声明，缺一个都启动失败：

```java
@MucpDriverBinding(id = "database-driver", connector = "database-connector", defaultDriver = true)
public class BuiltinDatabaseDriver extends AbstractDriver { ... }
```

配置里的 `id` / `connector` 必须与注解一致；配置只能改 `class` / `source` / `default` / `options`（`class` 变了就换实现）。

### 3.3 授权策略

```yaml
authStrategies:
  - id: oauth2-demo
    class: com.example.OAuth2Strategy   # 省略则用内置同名策略
    description: 自定义 OAuth2
```

内置 5 种：`form-cookie`、`token-header`、`basic`、`password`、`imap-password`。驱动通过 `options`、型号通过 `auth`、端点通过 `auth` 引用同一个 id。

### 3.4 指纹

只补三类信息，标准端口的归属由 `systems[].ports` 自动生成，不必重复写：

```yaml
fingerprints:
  ports:                                 # 例外端口 / 端口段 / 冲突端口消歧
    - {name: ssh, port: 22, connector: ssh-connector, system: linux, protocol: ssh, confidence: 95}
    - {name: intranet-web, portMin: 9000, portMax: 9100, connector: web-connector, protocol: http, confidence: 60}
  services:                              # 非端口证据：横幅 / 响应头 / 版本抽取
    - name: jenkins-header
      header: {X-Jenkins: ".+"}
      connector: web-connector
      system: jenkins
      versionRegex: "([0-9]+\\.[0-9]+)"
      confidence: 95
  unsupported:                           # 认得出但没建模，直接给提示
    - {port: 6379, hint: "Redis（MUCP v1 未建模）"}
```

上层同 `name` 覆盖，新 `name` 新增。

### 3.5 端点

```yaml
endpoints:
  github:                        # key 就是 connect 时传的 endpointKey
    system: github               # 只写小类，连接器由目录反查
    credential: vault://sample/github
    auth: oauth2-demo            # 端点级授权覆盖
  mysql_local:
    system: mysql
    version: 8.0.36              # 决定 JDBC 驱动类名
    host: 127.0.0.1
    credential: vault://sample/mysql
  pg_report:
    url: jdbc:postgresql://10.0.0.22:5432/report   # 只给 URL，host/port/方言自动拆
  spring-bean-demo:
    connector: web-connector
    host: bean.corp.internal
    port: 8080
    mucpDriver: spring-bean-web-driver
```

字段全集：`connector` / `system` / `version` / `host` / `port` / `url` / `protocol` / `auth` / `mucpDriver` / `credential` / `credentialRef` / `homeUrl` / `send`。

## 4. 端点解析：逐字段取第一个非空

```text
端点显式 > 指纹识别 > 上层目录 > 内置目录 > 连接器默认型号
```

每个字段独立判定，并在结果里标记来源（`user` / `probe` / `catalog`）：

| 字段 | 顺序 |
|---|---|
| connector | 显式 → 型号归属 → 指纹规则 → 端口索引 → 报错 |
| system | 显式 → 指纹规则 → 端口索引 → 连接器默认型号 |
| protocol | 显式 → URL 的 http(s) → 型号默认 → 指纹规则 |
| host | 显式 host → URL 主机 → 型号默认 host |
| port | 显式 port → URL 端口 → 型号第一个端口 |
| 底层驱动类 | 型号 + version → 版本段 `class` |
| mucpDriver | 显式（必须属于该连接器）→ 连接器默认驱动 |
| auth | 显式 → 型号默认 |
| send | 端点显式 → 型号默认 |

诊断接口把 `sources` 原样吐出，能一眼看出"这个驱动是谁给的"：

```json
{"connector":"web-connector","system":"github","protocol":"https","host":"github.com","port":443,
 "mucpDriver":"web-driver","driverClass":null,"auth":"token-header",
 "sources":{"connector":"user","system":"user","protocol":"catalog","host":"catalog","port":"catalog"}}
```

`driverClass` 为 `null` 表示该型号没有版本段，底层类名由驱动内置默认决定（Web `HttpURLConnection`、SSH JSch、邮件 `jakarta.mail.Session`）；只有需要按版本换类的型号（各类数据库）才写 `versions`。

解析在**启动时**做完，错在启动期就失败，不留到运行期。

## 5. 端口归属与冲突

- `systems[].ports` 自动生成"端口 → 型号"索引，**不需要额外写指图规则**。
- 同一端口被多个型号占用时不进索引（避免随机命中），启动日志会列出冲突端口。
- 冲突端口（如 22 被多个 SSH 型号、443 被多个 Web 型号占用）要么**显式写 system**，要么在 `fingerprints.ports` 里写一条消歧规则。
- `unsupported` 命中且用户没显式声明型号时直接报错，不猜。

## 6. 扩展点

| 想做什么 | 怎么做 |
|---|---|
| 加一个型号 | 只改 YAML：`connectors.<id>.systems.<key>`，不用写代码 |
| 换某个型号的底层驱动类 | 改它的 `versions[].class` |
| 换 MUCP 驱动实现 | `mucpDrivers[].class`（保持 id / connector 不变） |
| 加一个 MUCP 驱动 | 类上写 `@MucpDriverBinding(id, connector)` + `META-INF/services` 登记；或声明 `@Bean`（starter 自动登记）；或在 YAML 里写 `source: classpath` |
| 从远端下发驱动 | `source: download` + `location` / `sha256` / `signature`，双校验通过才加载 |
| 加一类连接器 | 实现 `MucpConnector` + `META-INF/services`，再在 `connectors` 下加条目并给它挂一个驱动 |
| 加授权方式 | 实现 `AuthStrategy`，在 `authStrategies` 里给 `id` + `class`，或声明 Bean |
| 加识别规则 | `fingerprints.ports` / `fingerprints.services` |

## 7. 启动即失败的校验清单

1. 连接器 `default` 指向不存在的型号；
2. 型号没有 `protocol`；
3. 版本段没有 `class`；
4. 驱动没写 `connector`，或 `connector` 不存在；
5. 驱动类没有 `@MucpDriverBinding`，或其 `id` / `connector` 与配置不一致；
6. 驱动 id 重复 / 驱动类名重复（DUPLICATE CLASS）；
7. 连接器没有可用驱动，或有多个默认驱动；
8. 端点解析不出 connector / system / host / port；
9. 端点显式指定的 `mucpDriver` 不属于该连接器；
10. 端口命中 `unsupported` 且未显式声明型号；
11. 运行时参数非法（超时、TTL、`mcpServer` 前缀、签名密钥长度）。

## 8. 与 v0 的差异（为什么删掉那一堆）

| v0 | v1 | 原因 |
|---|---|---|
| 大类驱动表（`family-drivers`）+ 小类驱动表（`driver-configs`）+ `drivers` 三处重复 | 一张 `mucpDrivers` | 同一事实只写一次，少一层形状转换 |
| 驱动身份 `className@version` | 身份就是 `id`，无版本 | 驱动是"谁来开连接"，与目标版本无关 |
| `priority * 1000 - 100000` 打分选驱动 | 逐字段取第一个非空 | 选择过程可解释，出错能定位到字段 |
| 指纹分散在 Java 静态表 + 单独 yml + `drivers` | 合并进 `mucp-default.yml` | 消除同一事实多处矛盾（例如 993 既指 mail 又指 163） |
| `ConfigMerger` 三层合并 | 一个 `CatalogLoader.mergeInto` | 合并语义只有一种 |
| 端点必须自带 host/port/driver | 只需 `system` + `credential` | 上层少写、下层兜底 |
| 大类驱动也要显式配置 | 不写就用内置默认驱动 + 默认型号 | 开箱即用 |

## 9. 端到端验证

> 想看"配置怎么一步步变成连接与能力调用"的完整推演（含真实日志与返回值），
> 见 [`walkthrough-v1.md`](walkthrough-v1.md)。

```bash
mvn -o test                     # 41 个测试：目录模型 17 + 运行时 17 + 示例 7
# 纯 Java：内置目录 + 演示端点，四类各跑一遍 connect + invoke
mvn -o package -DskipTests && java -jar mucp/target/mucp-1.0.0-exec.jar --brief
# Spring Boot：四大类全配 + 覆盖示例 + 审计落库（默认 H2）
mvn -pl mucp-spring-boot-sample spring-boot:run
```
