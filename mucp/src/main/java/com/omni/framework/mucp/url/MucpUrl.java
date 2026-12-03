package com.omni.framework.mucp.url;

import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.Endpoint;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MUCP 连接 URL：整条链路唯一的传输格式，等价 JDBC 的 url。
 *
 * <p>两段结构：
 * <ul>
 *   <li>用户段：{@code mucp:mysql://localhost:3306/demo?useSSL=false} 或裸 {@code host:port}，
 *       只描述用户写了什么，不做推断。</li>
 *   <li>补充段：{@link #withResolved} 在解析与探测之后写回 connector / system / driver 等。
 *       探测只"补充或修正 URL 上的信息"，不另造传输对象往下传。</li>
 * </ul>
 */
public final class MucpUrl {

    private static final Pattern MUCP_HINT = Pattern.compile(
            "^mucp:([a-zA-Z][a-zA-Z0-9+._-]*):?//([^/?#]+)(?:/([^?#]*))?(?:\\?([^#]*))?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern MUCP_BARE = Pattern.compile(
            "^mucp://([^/?#]+)(?:/([^?#]*))?(?:\\?([^#]*))?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HOST_PORT = Pattern.compile("^([^:/?#]+):(\\d{1,5})$");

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

    /** 授权方案：URL 指定策略时由策略写回，未指定时由驱动声明兜底。 */
    private final String authScheme;
    private final String authTokenRef;
    private final String authExpiresAt;

    private MucpUrl(String raw, boolean mucpScheme, String hint, String host, Integer port,
                    String path, Map<String, String> params, String connectorId, String systemType,
                    String driverId, String version, String credential, String auth, String homeUrl,
                    String authScheme, String authTokenRef, String authExpiresAt) {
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
        this.authScheme = authScheme;
        this.authTokenRef = authTokenRef;
        this.authExpiresAt = authExpiresAt;
    }

    /** 解析 URL：裸端点或 mucp: 协议 URL；格式错误立即失败，不做猜测。 */
    public static MucpUrl parse(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_URL_INVALID, "url 不能为空");
        }
        String value = raw.trim();
        if (value.toLowerCase().startsWith("mucp:")) {
            return parseMucp(value);
        }
        return parseBare(value);
    }

    /** 由结构化字段直接构造（配置端点转换用），不经字符串解析。 */
    public static MucpUrl of(String host, Integer port, String path, String hint,
                             Map<String, String> params) {
        Map<String, String> safe = params == null
                ? new LinkedHashMap<String, String>() : new LinkedHashMap<String, String>(params);
        return new MucpUrl(compose(hint, host, port, path, safe), true, hint, host, port,
                path, safe, null, null, null, null, null, null, null, null, null, null);
    }

    private static MucpUrl parseMucp(String value) {
        Matcher hinted = MUCP_HINT.matcher(value);
        if (hinted.matches()) {
            return build(value, true, hinted.group(1), hinted.group(2),
                    hinted.group(3), hinted.group(4));
        }
        Matcher bare = MUCP_BARE.matcher(value);
        if (bare.matches()) {
            return build(value, true, null, bare.group(1), bare.group(2), bare.group(3));
        }
        throw new MucpException(MucpErrorCode.MUCP_URL_INVALID,
                "mucp URL 格式非法（应为 mucp:协议//host:port/db?参数）: " + value);
    }

    private static MucpUrl parseBare(String value) {
        if (HOST_PORT.matcher(value).matches()) {
            return build(value, false, null, value, null, null);
        }
        if (value.indexOf(':') < 0 && value.indexOf('/') < 0 && value.indexOf('?') < 0) {
            return build(value, false, null, value, null, null);
        }
        throw new MucpException(MucpErrorCode.MUCP_URL_INVALID,
                "端点 URL 格式非法（应为 host:port 或 mucp:协议//...）: " + value);
    }

    private static MucpUrl build(String raw, boolean scheme, String hint, String authority,
                                 String path, String query) {
        Matcher hostPort = HOST_PORT.matcher(authority == null ? "" : authority);
        String host = hostPort.matches() ? hostPort.group(1) : authority;
        Integer port = hostPort.matches() ? parsePort(hostPort.group(2)) : null;
        if (host == null || host.trim().isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_URL_INVALID, "url 缺少 host: " + raw);
        }
        return new MucpUrl(raw, scheme, hint, host, port, path, parseParams(query),
                null, null, null, null, null, null, null, null, null, null);
    }

    /**
     * 解析/探测补全：把 connector / system / driver 等写回 URL。
     * 返回新实例，原 URL 不变——探测只补充或修正，不改写用户输入。
     */
    public MucpUrl withResolved(String connectorId, String systemType, String driverId,
                                String version, String credential, String auth, String homeUrl) {
        return new MucpUrl(raw, mucpScheme, hint, host, port, path,
                new LinkedHashMap<String, String>(params),
                connectorId, systemType, driverId, version, credential, auth, homeUrl,
                authScheme, authTokenRef, authExpiresAt);
    }

    /**
     * 写入授权方案：由策略在执行时补全，是建连的输入而不是产物。
     * 返回新实例，连接构造时从这里取授权态；凭证原文不得写入。
     */
    public MucpUrl withAuthorized(String authScheme, String authTokenRef, String authExpiresAt) {
        return new MucpUrl(raw, mucpScheme, hint, host, port, path,
                new LinkedHashMap<String, String>(params),
                connectorId, systemType, driverId, version, credential, auth, homeUrl,
                authScheme, authTokenRef, authExpiresAt);
    }

    /** 探测补充的零散信息（如型号版本段给出的 driverClass）写进参数段。 */
    public MucpUrl withParam(String key, String value) {
        Map<String, String> merged = new LinkedHashMap<String, String>(params);
        if (value == null || value.trim().isEmpty()) {
            merged.remove(key);
        } else {
            merged.put(key, value);
        }
        return new MucpUrl(raw, mucpScheme, hint, host, port, path, merged,
                connectorId, systemType, driverId, version, credential, auth, homeUrl,
                authScheme, authTokenRef, authExpiresAt);
    }

    /** 端口补全：目录给出默认端口时回写，避免下游再判空。 */
    public MucpUrl withPort(Integer port) {
        return new MucpUrl(raw, mucpScheme, hint, host, port, path,
                new LinkedHashMap<String, String>(params),
                connectorId, systemType, driverId, version, credential, auth, homeUrl,
                authScheme, authTokenRef, authExpiresAt);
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

    /** 是否 mock 运行：由上层在探测阶段写入参数段，驱动与连接器都从这里取。 */
    public boolean isMock() {
        return "true".equalsIgnoreCase(param("mock"));
    }

    /** 请求超时（毫秒）：同样由上层写入，缺失时用 5000。 */
    public int timeoutMs() {
        String value = param("timeoutMs");
        if (value == null || value.trim().isEmpty()) {
            return 5000;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return 5000;
        }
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
    public String getAuthScheme() { return authScheme; }
    public String getAuthTokenRef() { return authTokenRef; }
    public String getAuthExpiresAt() { return authExpiresAt; }

    @Override
    public String toString() {
        return raw;
    }
}
