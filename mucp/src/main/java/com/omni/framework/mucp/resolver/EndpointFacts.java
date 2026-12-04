package com.omni.framework.mucp.resolver;

import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.probe.ProbeVerdict;
import com.omni.framework.mucp.url.MucpUrl;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 端点事实（L2）：每个字段一个生效值 + 它来自哪一层。
 *
 * <p>唯一写入者是 {@link EndpointResolver#resolve}；探测要改判时不直接 set，而是走
 * {@link #merge(ProbeVerdict, MucpCatalog)}——合并规则只在这里，别处不许再判
 * "用户显式还是探测更准"。</p>
 *
 * <p>唯一出口是 {@link #toUrl()}（T3），只允许 L3 建连与日志/移交调用；
 * 层间传递用本对象，不再反解 URL。</p>
 */
public final class EndpointFacts {

    /** 字段来源：用户显式 / 目录推断（含端口指纹）/ 探测结论 / 目录默认。 */
    public static final String USER = "user";
    public static final String PROBE = "probe";
    public static final String CATALOG = "catalog";

    private String key;
    private String connectorId;
    private String systemKey;
    private String driverId;
    private String driverClassName;
    private String host;
    private Integer port;
    private String path;
    private String protocol;
    private String version;
    private String auth;
    private String credentialRef;
    private String homeUrl;
    private final Map<String, String> params = new LinkedHashMap<String, String>();
    private final Map<String, String> sources = new LinkedHashMap<String, String>();

    EndpointFacts() {
    }

    // ===== 写入（包内可见：解析器与 merge 是仅有的两个写入点） =====

    void set(String field, String value, String origin) {
        if ("key".equals(field)) {
            key = value;
        } else if ("connector".equals(field)) {
            connectorId = value;
        } else if ("system".equals(field)) {
            systemKey = value;
        } else if ("driver".equals(field)) {
            driverId = value;
        } else if ("driverClass".equals(field)) {
            driverClassName = value;
        } else if ("host".equals(field)) {
            host = value;
        } else if ("path".equals(field)) {
            path = value;
        } else if ("protocol".equals(field)) {
            protocol = value;
        } else if ("version".equals(field)) {
            version = value;
        } else if ("auth".equals(field)) {
            auth = value;
        } else if ("credential".equals(field)) {
            credentialRef = value;
        } else if ("homeUrl".equals(field)) {
            homeUrl = value;
        } else {
            throw new IllegalArgumentException("未知字段: " + field);
        }
        if (origin != null) {
            sources.put(field, origin);
        }
    }

    void setPort(Integer port, String origin) {
        this.port = port;
        sources.put("port", origin);
    }

    void putParams(Map<String, String> values) {
        if (values != null) {
            params.putAll(values);
        }
    }

    /**
     * 应用探测结论：<b>合并规则的唯一入口</b>。
     *
     * <table>
     *   <tr><th>条件</th><th>动作</th></tr>
     *   <tr><td>用户显式指定 connector</td><td>connector 不变；system 可细化，但必须仍属该 connector</td></tr>
     *   <tr><td>未显式 + 已识别 + 置信度 ≥ 70</td><td>采用探测的 connector / system / version / homeUrl</td></tr>
     *   <tr><td>未显式 + 30 ≤ 置信度 &lt; 70</td><td>只补 version / homeUrl，不改归属</td></tr>
     *   <tr><td>置信度 &lt; 30 或未识别</td><td>全部忽略，保留解析结果</td></tr>
     * </table>
     *
     * <p>用户显式写下的 system 与 connector 同权：探测不得把它改成目录里另一个型号。
     * 探测给出的型号必须能在目录中查到，否则视为"不表态"——端口只是候选，型号必须以目录为准。</p>
     *
     * @return 新的 facts（原对象不变），便于对比"探测前/探测后"
     */
    public EndpointFacts merge(ProbeVerdict verdict, MucpCatalog catalog) {
        if (verdict == null || catalog == null || !verdict.isRecognized()) {
            return this;
        }
        boolean explicitConnector = USER.equals(sources.get("connector"));
        boolean explicitSystem = USER.equals(sources.get("system"));

        EndpointFacts next = copy();
        String candidateConnector = connector(verdict, catalog);
        boolean adoptConnector = !explicitConnector
                && verdict.confidentAt(ProbeVerdict.ADOPT_CONFIDENCE)
                && candidateConnector != null;
        if (explicitConnector && candidateConnector != null
                && !candidateConnector.equals(connectorId)) {
            // 用户点名了连接器，探测看到的别的东西不改归属
            candidateConnector = null;
        }

        String targetConnector = adoptConnector ? candidateConnector : connectorId;
        String candidateSystem = verdict.getSystemKey();
        // 型号必须在目标连接器下真实存在，否则视为"不表态"
        boolean adoptSystem = !explicitSystem
                && candidateSystem != null
                && !candidateSystem.equals(systemKey)
                && catalog.system(targetConnector, candidateSystem) != null
                && verdict.confidentAt(ProbeVerdict.PATCH_CONFIDENCE);

        if (adoptConnector) {
            next.set("connector", candidateConnector, PROBE);
        }
        if (adoptSystem) {
            next.set("system", candidateSystem, PROBE);
        }

        if (adoptConnector || adoptSystem) {
            rebind(next, catalog, verdict);
        }

        // 弱信息：版本与首页只在用户没写时补，且不影响归属
        if (verdict.getVersion() != null && (version == null || version.trim().isEmpty())) {
            next.set("version", verdict.getVersion(), PROBE);
            // 版本变了，版本段映射的驱动类名必须跟着走，否则加载的是旧版驱动
            if (!USER.equals(next.sources.get("driver"))) {
                MucpCatalog.System system = catalog.system(next.connectorId, next.systemKey);
                MucpCatalog.Band band = system == null ? null : system.band(verdict.getVersion());
                if (band != null) {
                    next.set("driverClass", band.getClassName(), PROBE);
                }
            }
        }
        if (verdict.getHomeUrl() != null && (homeUrl == null || homeUrl.trim().isEmpty())) {
            next.set("homeUrl", verdict.getHomeUrl(), PROBE);
        }
        return next;
    }

    /** 归属变化后重算协议、驱动与驱动类名：一个字段变了，派生字段必须跟着走。 */
    private static void rebind(EndpointFacts next, MucpCatalog catalog, ProbeVerdict verdict) {
        MucpCatalog.System system = catalog.system(next.connectorId, next.systemKey);
        if (system == null) {
            next.set("system", catalog.defaultSystem(next.connectorId), CATALOG);
            system = catalog.system(next.connectorId, next.systemKey);
        }
        if (USER.equals(next.sources.get("driver"))) {
            return;
        }
        MucpCatalog.Driver driver = catalog.defaultDriver(next.connectorId);
        if (driver == null) {
            return;
        }
        next.set("driver", driver.getId(), PROBE);
        if (system != null) {
            next.set("protocol", system.getProtocol(), PROBE);
            MucpCatalog.Band band = system.band(verdict == null ? next.version : verdict.getVersion());
            next.set("driverClass", band == null ? null : band.getClassName(), PROBE);
            if (!USER.equals(next.sources.get("homeUrl"))) {
                next.set("homeUrl", defaultHome(system.getProtocol(), next.host, next.port), CATALOG);
            }
        }
    }

    /** http(s) 型号的默认首页；其他协议没有"首页"这个概念。 */
    static String defaultHome(String protocol, String host, Integer port) {
        if (!"http".equalsIgnoreCase(protocol) && !"https".equalsIgnoreCase(protocol)) {
            return null;
        }
        boolean standard = ("http".equalsIgnoreCase(protocol) && port != null && port == 80)
                || ("https".equalsIgnoreCase(protocol) && port != null && port == 443);
        return protocol.toLowerCase() + "://" + host + (standard ? "" : ":" + port);
    }

    /** 探测给的连接器：显式给了就用它（必须在目录中），否则按型号反查。 */
    private static String connector(ProbeVerdict verdict, MucpCatalog catalog) {
        String declared = verdict.getConnectorId();
        if (declared != null && catalog.connector(declared) != null) {
            return declared;
        }
        String derived = catalog.connectorOfSystem(verdict.getSystemKey());
        return derived != null && catalog.connector(derived) != null ? derived : null;
    }

    private EndpointFacts copy() {
        EndpointFacts copy = new EndpointFacts();
        copy.key = key;
        copy.connectorId = connectorId;
        copy.systemKey = systemKey;
        copy.driverId = driverId;
        copy.driverClassName = driverClassName;
        copy.host = host;
        copy.port = port;
        copy.path = path;
        copy.protocol = protocol;
        copy.version = version;
        copy.auth = auth;
        copy.credentialRef = credentialRef;
        copy.homeUrl = homeUrl;
        copy.params.putAll(params);
        copy.sources.putAll(sources);
        return copy;
    }

    /** T3 编码：事实 → 连接 URL。这是唯一允许构造 URL 的地方。 */
    public MucpUrl toUrl() {
        return MucpUrl.builder(host, port, path)
                .hint(systemKey)
                .connector(connectorId)
                .system(systemKey)
                .driver(driverId)
                .version(version)
                .credential(credentialRef)
                .auth(auth)
                .homeUrl(homeUrl)
                .params(params)
                .create();
    }

    /** 诊断输出：每个字段的生效值与来源。 */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        map.put("key", key);
        map.put("connector", connectorId);
        map.put("system", systemKey);
        map.put("host", host);
        map.put("port", port);
        map.put("path", path);
        map.put("protocol", protocol);
        map.put("version", version);
        map.put("auth", auth);
        map.put("mucpDriver", driverId);
        map.put("driverClass", driverClassName);
        map.put("credential", credentialRef);
        map.put("homeUrl", homeUrl);
        if (!params.isEmpty()) {
            map.put("params", new LinkedHashMap<String, String>(params));
        }
        map.put("sources", new LinkedHashMap<String, String>(sources));
        return map;
    }

    public String getKey() { return key; }

    public String getConnectorId() { return connectorId; }

    public String getSystemKey() { return systemKey; }

    public String getDriverId() { return driverId; }

    public String getDriverClassName() { return driverClassName; }

    public String getHost() { return host; }

    public Integer getPort() { return port; }

    public String getPath() { return path; }

    /**
     * 线路协议：由目录型号决定，用户不可写、不进 URL，只在这里存生效值。
     *
     * <p>与 host / port 同级——目录给默认值，facts 存最终值，下游不必各自硬编码或再看目录。</p>
     */
    public String getProtocol() { return protocol; }

    public String getVersion() { return version; }

    public String getAuth() { return auth; }

    public String getCredentialRef() { return credentialRef; }

    public String getHomeUrl() { return homeUrl; }

    public Map<String, String> getParams() {
        return Collections.unmodifiableMap(params);
    }

    public Map<String, String> getSources() {
        return new LinkedHashMap<String, String>(sources);
    }
}
