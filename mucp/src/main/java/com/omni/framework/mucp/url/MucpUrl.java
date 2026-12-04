package com.omni.framework.mucp.url;

import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.probe.ProbeVerdict;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MUCP 连接 URL：边界格式，等价 JDBC 的 url。
 *
 * <p>只允许出现在三个位置：用户输入的字符串、L3 建连入参、日志与 MCP 移交输出。
 * 层间传递用 {@code EndpointSpec} / {@code EndpointFacts}，不许反解 URL。</p>
 *
 * <p>三种输入形态收敛到同一结构：{@code mucp:mysql://host:3306/db}、
 * {@code jdbc:postgresql://host:5432/app}、{@code https://host/path}，以及裸 {@code host:port}。
 * 解析只做字符串 → 字段，不推断、不查目录。</p>
 *
 * <p>探测结论在 URL 上只留三个只读快照字段（probeId / probeConfidence / probeProtocol），
 * 由编排器在 T3 之后写一次，没有任何代码用它做决策。</p>
 */
public final class MucpUrl {

    private static final Pattern MUCP_HINT = Pattern.compile(
            "^mucp:([a-zA-Z][a-zA-Z0-9+._-]*):?//([^/?#]+)(?:/([^?#]*))?(?:\\?([^#]*))?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern MUCP_BARE = Pattern.compile(
            "^mucp://([^/?#]+)(?:/([^?#]*))?(?:\\?([^#]*))?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HOST_PORT = Pattern.compile("^([^:/?#]+):(\\d{1,5})$");
    private static final Pattern JDBC_URL = Pattern.compile(
            "^jdbc:([a-z0-9]+):?//([^:/?#]+)(?::(\\d{1,5}))?(?:/([^?#]*))?(?:\\?([^#]*))?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HTTP_URL = Pattern.compile(
            "^(https?)://([^:/?#]+)(?::(\\d{1,5}))?(?:/([^?#]*))?(?:\\?([^#]*))?$",
            Pattern.CASE_INSENSITIVE);

    /** 控制面参数：解析时提升为字段，不再留在业务参数里。 */
    private static final String[] CONTROL_KEYS = {
            "connector", "system", "driver", "version", "credential", "auth", "homeUrl"};

    private final String raw;
    private final boolean mucpScheme;
    private final String hint;
    private final String host;
    private final Integer port;
    private final String path;
    private final Map<String, String> params;

    private final String connectorId;
    private final String systemType;
    private final String driverId;
    private final String version;
    private final String credential;
    private final String auth;
    private final String homeUrl;

    private MucpUrl(String raw, boolean mucpScheme, String hint, String host, Integer port,
                    String path, Map<String, String> params, String connectorId, String systemType,
                    String driverId, String version, String credential, String auth, String homeUrl) {
        this.raw = raw;
        this.mucpScheme = mucpScheme;
        this.hint = hint;
        this.host = host;
        this.port = port;
        this.path = path;
        this.params = Collections.unmodifiableMap(params);
        this.connectorId = connectorId;
        this.systemType = systemType;
        this.driverId = driverId;
        this.version = version;
        this.credential = credential;
        this.auth = auth;
        this.homeUrl = homeUrl;
    }

    // ===== 解析（T1 的字符串形态） =====

    /** 解析 URL：裸端点、mucp: 协议、jdbc: 子协议、http(s) 均可；格式错误立即失败，不做猜测。 */
    public static MucpUrl parse(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_URL_INVALID, "url 不能为空");
        }
        String value = raw.trim();
        String lower = value.toLowerCase();
        if (lower.startsWith("mucp:")) {
            return parseMucp(value);
        }
        if (lower.startsWith("jdbc:")) {
            Matcher jdbc = JDBC_URL.matcher(value);
            if (jdbc.matches()) {
                return build(value, true, jdbc.group(1), jdbc.group(2), jdbc.group(3),
                        jdbc.group(4), jdbc.group(5));
            }
        }
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            Matcher http = HTTP_URL.matcher(value);
            if (http.matches()) {
                return build(value, true, http.group(1), http.group(2), http.group(3),
                        http.group(4), http.group(5));
            }
        }
        return parseBare(value);
    }

    private static MucpUrl parseMucp(String value) {
        Matcher hinted = MUCP_HINT.matcher(value);
        if (hinted.matches()) {
            return build(value, true, hinted.group(1), hinted.group(2), null,
                    hinted.group(3), hinted.group(4));
        }
        Matcher bare = MUCP_BARE.matcher(value);
        if (bare.matches()) {
            return build(value, true, null, bare.group(1), null, bare.group(2), bare.group(3));
        }
        throw new MucpException(MucpErrorCode.MUCP_URL_INVALID,
                "mucp URL 格式非法（应为 mucp:协议//host:port/db?参数）: " + value);
    }

    private static MucpUrl parseBare(String value) {
        if (HOST_PORT.matcher(value).matches()) {
            return build(value, false, null, value, null, null, null);
        }
        if (value.indexOf(':') < 0 && value.indexOf('/') < 0 && value.indexOf('?') < 0) {
            return build(value, false, null, value, null, null, null);
        }
        throw new MucpException(MucpErrorCode.MUCP_URL_INVALID,
                "端点 URL 格式非法（应为 host:port、mucp:协议//...、jdbc:子协议//... 或 http(s)://...）: "
                        + value);
    }

    /**
     * 构造并"提升"保留参数：{@code ?auth= / ?credential= / ?driver= / ?version= / ?connector=}
     * 直接落成字段，用户仍可用一次写全的唯一入口。
     */
    private static MucpUrl create(String raw, boolean scheme, String hint, String host, Integer port,
                                  String path, Map<String, String> params) {
        return new MucpUrl(raw, scheme, hint, host, port, path, params,
                params.get("connector"), params.get("system"), params.get("driver"),
                params.get("version"), params.get("credential"), params.get("auth"),
                params.get("homeUrl"));
    }

    private static MucpUrl build(String raw, boolean scheme, String hint, String authority,
                                 String explicitPort, String path, String query) {
        Matcher hostPort = HOST_PORT.matcher(authority == null ? "" : authority);
        String host = hostPort.matches() ? hostPort.group(1) : authority;
        Integer port = hostPort.matches() ? parsePort(hostPort.group(2))
                : (explicitPort == null ? null : parsePort(explicitPort));
        if (host == null || host.trim().isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_URL_INVALID, "url 缺少 host: " + raw);
        }
        return create(raw, scheme, hint, host, port, path, parseParams(query));
    }

    // ===== 构造（只被 EndpointFacts.toUrl 与测试使用） =====

    /** 结构化构造入口：T3 编码用它，字段有名、顺序不依赖位置。 */
    public static Builder builder(String host, Integer port, String path) {
        return new Builder(host, port, path);
    }

    /** 探测快照：只写三个只读标签，供连接展示与日志，不参与任何判定。 */
    public MucpUrl withProbe(ProbeVerdict verdict) {
        Map<String, String> merged = new LinkedHashMap<String, String>(params);
        merged.remove("probeId");
        merged.remove("probeConfidence");
        merged.remove("probeProtocol");
        if (verdict != null) {
            put(merged, "probeId", verdict.getProbeId());
            put(merged, "probeConfidence", String.valueOf(verdict.getConfidence()));
            put(merged, "probeProtocol", verdict.getProtocol());
        }
        return new MucpUrl(raw, mucpScheme, hint, host, port, path, merged,
                connectorId, systemType, driverId, version, credential, auth, homeUrl);
    }

    private static void put(Map<String, String> target, String key, String value) {
        if (value != null && !value.trim().isEmpty()) {
            target.put(key, value);
        }
    }

    /**
     * @deprecated URL 只承载业务参数与探测快照；控制信息一律走字段。
     *             需要新的连接 URL 时用 {@link #builder}。
     */
    @Deprecated
    public MucpUrl withParam(String key, String value) {
        Map<String, String> merged = new LinkedHashMap<String, String>(params);
        if (value == null || value.trim().isEmpty()) {
            merged.remove(key);
        } else {
            merged.put(key, value);
        }
        return new MucpUrl(raw, mucpScheme, hint, host, port, path, merged,
                connectorId, systemType, driverId, version, credential, auth, homeUrl);
    }

    private static Integer parsePort(String value) {
        try {
            int port = Integer.parseInt(value);
            if (port < 1 || port > 65535) {
                throw new MucpException(MucpErrorCode.MUCP_URL_INVALID, "端口越界: " + value);
            }
            return port;
        } catch (NumberFormatException e) {
            throw new MucpException(MucpErrorCode.MUCP_URL_INVALID, "端口非法: " + value);
        }
    }

    private static Map<String, String> parseParams(String query) {
        Map<String, String> result = new LinkedHashMap<String, String>();
        if (query == null || query.trim().isEmpty()) {
            return result;
        }
        for (String pair : query.split("&")) {
            if (pair.trim().isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String key = (eq < 0 ? pair : pair.substring(0, eq)).trim();
            String value = eq < 0 ? "" : pair.substring(eq + 1).trim();
            if (!key.isEmpty()) {
                result.put(key, decode(value));
            }
        }
        return result;
    }

    private static String decode(String value) {
        try {
            return java.net.URLDecoder.decode(value, "UTF-8");
        } catch (Exception e) {
            return value;
        }
    }

    private static String compose(String hint, String host, Integer port, String path,
                                  Map<String, String> params) {
        StringBuilder url = new StringBuilder("mucp:");
        if (hint != null && !hint.trim().isEmpty()) {
            url.append(hint);
        }
        url.append("://").append(host);
        if (port != null) {
            url.append(':').append(port);
        }
        if (path != null && !path.trim().isEmpty()) {
            url.append('/').append(path);
        }
        if (!params.isEmpty()) {
            url.append('?');
            boolean first = true;
            for (Map.Entry<String, String> entry : params.entrySet()) {
                if (!first) {
                    url.append('&');
                }
                url.append(entry.getKey()).append('=').append(entry.getValue());
                first = false;
            }
        }
        return url.toString();
    }

    /** 控制面 Endpoint：端口必须在解析与探测之后已经确定。 */
    public Endpoint endpoint() {
        if (port == null) {
            throw new MucpException(MucpErrorCode.MUCP_URL_INVALID, "url 缺少端口: " + raw);
        }
        return Endpoint.of(host, port);
    }

    public String param(String key) {
        return params.get(key);
    }

    public String param(String key, String defaultValue) {
        String value = params.get(key);
        return value == null || value.trim().isEmpty() ? defaultValue : value;
    }

    /** 业务参数：去掉控制面键，facts 只透传业务参数。 */
    public Map<String, String> businessParams() {
        Map<String, String> business = new LinkedHashMap<String, String>(params);
        for (String key : CONTROL_KEYS) {
            business.remove(key);
        }
        return business;
    }

    public String getRaw() { return raw; }
    public boolean isMucpScheme() { return mucpScheme; }
    public String getHint() { return hint; }
    public String getHost() { return host; }
    public Integer getPort() { return port; }
    public String getPath() { return path; }
    public Map<String, String> getParams() { return params; }
    public String getConnectorId() { return connectorId; }
    public String getSystemType() { return systemType; }
    public String getDriverId() { return driverId; }
    public String getVersion() { return version; }
    public String getCredential() { return credential; }
    public String getAuth() { return auth; }
    public String getHomeUrl() { return homeUrl; }

    @Override
    public String toString() {
        return raw;
    }

    /** URL 构造器：字段有名，避免 7 个同类型参数按位置传错。 */
    public static final class Builder {
        private final String host;
        private final Integer port;
        private final String path;
        private final Map<String, String> params = new LinkedHashMap<String, String>();
        private String hint;
        private String connector;
        private String system;
        private String driver;
        private String version;
        private String credential;
        private String auth;
        private String homeUrl;

        private Builder(String host, Integer port, String path) {
            this.host = host;
            this.port = port;
            this.path = path;
        }

        public Builder hint(String hint) { this.hint = hint; return this; }
        public Builder connector(String connector) { this.connector = connector; return this; }
        public Builder system(String system) { this.system = system; return this; }
        public Builder driver(String driver) { this.driver = driver; return this; }
        public Builder version(String version) { this.version = version; return this; }
        public Builder credential(String credential) { this.credential = credential; return this; }
        public Builder auth(String auth) { this.auth = auth; return this; }
        public Builder homeUrl(String homeUrl) { this.homeUrl = homeUrl; return this; }

        public Builder param(String key, String value) {
            if (key != null && value != null && !value.trim().isEmpty()) {
                params.put(key, value);
            }
            return this;
        }

        public Builder params(Map<String, String> values) {
            if (values != null) {
                params.putAll(values);
            }
            return this;
        }

        public MucpUrl create() {
            if (host == null || host.trim().isEmpty()) {
                throw new MucpException(MucpErrorCode.MUCP_URL_INVALID, "url 缺少 host");
            }
            String raw = compose(hint, host, port, path, params);
            return new MucpUrl(raw, true, hint, host, port, path,
                    new LinkedHashMap<String, String>(params),
                    connector, system, driver, version, credential, auth, homeUrl);
        }
    }
}
