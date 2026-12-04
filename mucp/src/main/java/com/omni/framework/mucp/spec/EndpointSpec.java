package com.omni.framework.mucp.spec;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

/**
 * 端点意图（L1）：用户写了什么，一个字段都不推断。
 *
 * <p>三种输入（URL 字符串 / YAML 端点 / 旧 URL + Properties）在这里归一，
 * 这是唯一允许读 {@link Properties} 的地方（T1）。归一之后不再有任何"两边都能读"的判断：
 * host 为空就是空，等 RESOLVE 报错或由目录补；型号、驱动、授权都只是"用户说了没"。</p>
 *
 * <p>不含运行时开关（mock / 超时 / TTL），也不含探测结论——那是 L2/L3 的产物。</p>
 */
public final class EndpointSpec {

    private String key;
    private String hint;
    private String host;
    private Integer port;
    private String path;
    private String connectorId;
    private String systemKey;
    private String version;
    private String driverId;
    private String auth;
    private String credentialRef;
    private String homeUrl;
    private final Map<String, String> params = new LinkedHashMap<String, String>();

    private EndpointSpec() {
    }

    // ===== 三个工厂，全部收敛到同一形态 =====

    /** 用户写 {@code mucp:...} / {@code host:port} / {@code jdbc:...} / {@code http(s)://...}。 */
    public static EndpointSpec of(String key, String url) {
        return of(key, MucpUrl.parse(url), null);
    }

    /** 旧入口兼容：URL + props，props 只在此处被读一次。 */
    public static EndpointSpec of(String key, String url, Properties props) {
        return of(key, MucpUrl.parse(url), props);
    }

    /** 已解析的 URL + props（编排层 PARSE 的落点）。 */
    public static EndpointSpec of(String key, MucpUrl url, Properties props) {
        EndpointSpec spec = new EndpointSpec();
        spec.key = requireKey(key);
        spec.hint = url.getHint();
        spec.host = url.getHost();
        spec.port = url.getPort();
        spec.path = url.getPath();
        spec.connectorId = url.getConnectorId();
        spec.systemKey = url.getSystemType();
        spec.driverId = url.getDriverId();
        spec.version = url.getVersion();
        spec.auth = url.getAuth();
        spec.credentialRef = url.getCredential();
        spec.homeUrl = url.getHomeUrl();
        spec.params.putAll(url.businessParams());
        spec.apply(props);
        spec.requireHost();
        return spec;
    }

    /** YAML / Java Bean 形态：{@code url} 与结构化字段并存时，结构化字段优先。 */
    public static EndpointSpec of(String key, MucpConfig.EndpointConfig config) {
        return of(key, config, null);
    }

    public static EndpointSpec of(String key, MucpConfig.EndpointConfig config, Properties props) {
        if (config == null) {
            throw new MucpException(MucpErrorCode.MUCP_URL_INVALID, "端点 " + key + " 配置为空");
        }
        EndpointSpec spec = new EndpointSpec();
        spec.key = requireKey(key);
        MucpUrl parsed = blank(config.getUrl()) ? null : MucpUrl.parse(config.getUrl());
        if (parsed != null) {
            spec.hint = parsed.getHint();
            spec.path = parsed.getPath();
            spec.params.putAll(parsed.businessParams());
        }
        spec.host = first(config.getEndpoint(), parsed == null ? null : parsed.getHost());
        spec.port = config.getPort() != null ? config.getPort()
                : (parsed == null ? null : parsed.getPort());
        spec.connectorId = first(config.getConnector(),
                parsed == null ? null : parsed.getConnectorId());
        spec.systemKey = first(config.getSystem(), parsed == null ? null : parsed.getSystemType());
        spec.driverId = first(config.getMucpDriver(), parsed == null ? null : parsed.getDriverId());
        spec.version = first(config.getVersion(), parsed == null ? null : parsed.getVersion());
        spec.auth = first(config.getAuth(), parsed == null ? null : parsed.getAuth());
        spec.credentialRef = first(config.credentialRef(),
                parsed == null ? null : parsed.getCredential());
        spec.homeUrl = first(config.getHomeUrl(), parsed == null ? null : parsed.getHomeUrl());
        spec.apply(props);
        return spec;
    }

    /**
     * props 覆盖：唯一读 Properties 的地方。只认控制面键，业务参数走 URL 或 YAML。
     */
    private void apply(Properties props) {
        if (props == null) {
            return;
        }
        connectorId = first(props.getProperty("connector"), connectorId);
        systemKey = first(first(props.getProperty("systemType"), props.getProperty("system")), systemKey);
        driverId = first(props.getProperty("driver"), driverId);
        version = first(props.getProperty("version"), version);
        auth = first(props.getProperty("auth"), auth);
        credentialRef = first(first(props.getProperty("credential"),
                props.getProperty("credentialRef")), credentialRef);
    }

    private void requireHost() {
        if (blank(host)) {
            throw new MucpException(MucpErrorCode.MUCP_URL_INVALID, "端点 " + key + " 缺少 host");
        }
    }

    private static String requireKey(String key) {
        if (blank(key)) {
            throw new MucpException(MucpErrorCode.MUCP_URL_INVALID, "端点 key 不能为空");
        }
        return key.trim();
    }

    private static String first(String value, String fallback) {
        return blank(value) ? fallback : value.trim();
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }

    public String key() { return key; }

    public String hint() { return hint; }

    public String host() { return host; }

    public Integer port() { return port; }

    public String path() { return path; }

    public String connectorId() { return connectorId; }

    public String systemKey() { return systemKey; }

    public String version() { return version; }

    public String driverId() { return driverId; }

    public String auth() { return auth; }

    public String credentialRef() { return credentialRef; }

    public String homeUrl() { return homeUrl; }

    public Map<String, String> params() {
        return Collections.unmodifiableMap(params);
    }

    @Override
    public String toString() {
        return "EndpointSpec{" + key + ", " + connectorId + "/" + systemKey
                + ", " + host + ":" + port + '}';
    }
}
