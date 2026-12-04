package com.omni.framework.mucp.resolver;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.catalog.Fingerprints;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 端点解析：逐字段取第一个非空值，并记录来源。
 *
 * <p>顺序固定为 {@code 端点显式 > 指纹识别 > 上层目录覆盖 > 内置目录 > 连接器默认型号}。
 * 每个字段独立判定，某个字段缺失不会影响其他字段已经命中的结果。</p>
 *
 * <p>解析结果在启动时算好，connect 直接消费；任何"无法判定"都在启动期报错，
 * 不把歧义留到运行期。</p>
 */
public final class EndpointResolver {

    private static final Pattern JDBC =
            Pattern.compile("^jdbc:([a-z0-9]+)://([^:/]+)(?::(\\d+))?(?:/.*)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern HTTP =
            Pattern.compile("^(https?)://([^:/]+)(?::(\\d+))?(?:/.*)?$", Pattern.CASE_INSENSITIVE);

    private EndpointResolver() {
    }

    public static MucpConfig resolveAll(MucpConfig config) {
        Map<String, ResolvedEndpoint> resolved = config.resolvedForWrite();
        resolved.clear();
        for (Map.Entry<String, MucpConfig.EndpointConfig> entry : config.getEndpoints().entrySet()) {
            resolved.put(entry.getKey(), resolve(entry.getKey(), entry.getValue(), config.getCatalog()));
        }
        return config;
    }

    public static ResolvedEndpoint resolve(String key, MucpConfig.EndpointConfig endpoint,
                                           MucpCatalog catalog) {
        if (endpoint == null) {
            throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE, "端点 " + key + " 配置为空");
        }
        ResolvedEndpoint result = new ResolvedEndpoint();
        result.setKey(key);

        UrlParts url = UrlParts.parse(endpoint.getUrl());
        Integer explicitPort = endpoint.getPort() != null ? endpoint.getPort() : url.port;
        Fingerprints.PortRule rule = explicitPort == null ? null
                : catalog.fingerprints().portRule(explicitPort);
        Map<Integer, MucpCatalog.PortBinding> index = catalog.portIndex();
        MucpCatalog.PortBinding binding = explicitPort == null ? null : index.get(explicitPort);

        // 0) 认得出但没建模的服务：用户没显式声明型号时直接给明确提示，不要瞎猜
        String hint = explicitPort == null ? null : catalog.fingerprints().unsupportedHint(explicitPort);
        if (hint != null && !notBlank(endpoint.getSystem()) && !notBlank(endpoint.getConnector())) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "端点 " + key + " 的端口 " + explicitPort + " 识别为未支持服务：" + hint);
        }

        // 1) 连接器：显式 > 型号归属 > 指纹规则 > 端口索引
        String connectorId = null;
        String connectorOrigin = ResolvedEndpoint.USER;
        if (notBlank(endpoint.getConnector())) {
            connectorId = endpoint.getConnector().trim();
        } else if (notBlank(endpoint.getSystem())) {
            connectorId = catalog.connectorOfSystem(endpoint.getSystem().trim());
            if (connectorId == null) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "端点 " + key + " 的型号 " + endpoint.getSystem() + " 不属于任何连接器");
            }
            connectorOrigin = ResolvedEndpoint.CATALOG;
        } else if (rule != null && notBlank(rule.getConnector())) {
            connectorId = rule.getConnector().trim();
            connectorOrigin = ResolvedEndpoint.PROBE;
        } else if (rule != null && notBlank(rule.getSystem())) {
            connectorId = catalog.connectorOfSystem(rule.getSystem().trim());
            connectorOrigin = ResolvedEndpoint.PROBE;
        } else if (binding != null) {
            connectorId = binding.getConnectorId();
            connectorOrigin = ResolvedEndpoint.PROBE;
        }
        if (connectorId == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "端点 " + key + " 无法判定连接器：请指定 connector 或 system，"
                            + "或确认端口 " + explicitPort + " 在目录中");
        }
        if (catalog.connector(connectorId) == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "端点 " + key + " 指定的连接器不存在: " + connectorId);
        }
        result.setConnectorId(connectorId);
        result.source("connector", connectorOrigin);

        // 2) 型号：显式 > 指纹规则 > 端口索引 > 连接器默认
        String systemKey = null;
        String systemOrigin = ResolvedEndpoint.USER;
        if (notBlank(endpoint.getSystem())) {
            systemKey = endpoint.getSystem().trim();
        } else if (rule != null && notBlank(rule.getSystem())
                && connectorId.equals(catalog.connectorOfSystem(rule.getSystem().trim()))) {
            systemKey = rule.getSystem().trim();
            systemOrigin = ResolvedEndpoint.PROBE;
        } else if (binding != null && connectorId.equals(binding.getConnectorId())) {
            systemKey = binding.getSystemKey();
            systemOrigin = ResolvedEndpoint.PROBE;
        }
        if (systemKey == null) {
            systemKey = catalog.defaultSystem(connectorId);
            systemOrigin = ResolvedEndpoint.CATALOG;
        }
        MucpCatalog.System system = catalog.system(connectorId, systemKey);
        if (system == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "连接器 " + connectorId + " 下没有型号 " + systemKey
                            + "，可用型号: " + keys(catalog.connector(connectorId)));
        }
        result.setSystemKey(systemKey);
        result.source("system", systemOrigin);

        if (hint != null && !ResolvedEndpoint.USER.equals(systemOrigin)) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "端点 " + key + " 的端口 " + explicitPort + " 识别为未支持服务：" + hint);
        }

        // 3) 协议：显式 > URL 的 http(s) > 型号默认 > 指纹规则
        String urlProtocol = "http".equalsIgnoreCase(url.protocol) || "https".equalsIgnoreCase(url.protocol)
                ? url.protocol : null;
        String protocol = first(endpoint.getProtocol(), urlProtocol,
                system.getProtocol(), rule == null ? null : rule.getProtocol());
        result.setProtocol(protocol);
        result.source("protocol", firstOrigin(endpoint.getProtocol(), urlProtocol, ResolvedEndpoint.CATALOG));

        // 4) 地址与端口
        String host = first(endpoint.getEndpoint(), url.host, system.getHost());
        if (host == null) {
            throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                    "端点 " + key + " 缺少 host（型号 " + systemKey + " 没有默认地址）");
        }
        Integer port = explicitPort;
        if (port == null && !system.getPorts().isEmpty()) {
            port = system.getPorts().get(0);
        }
        if (port == null) {
            throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                    "端点 " + key + " 缺少 port（型号 " + systemKey + " 没有默认端口）");
        }
        if (port < 1 || port > 65535) {
            throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                    "端点 " + key + " 的端口越界: " + port);
        }
        result.setHost(host);
        result.setPort(port);
        result.source("host", firstOrigin(endpoint.getEndpoint(), url.host, ResolvedEndpoint.CATALOG));
        result.source("port", explicitPort != null ? (endpoint.getPort() != null
                ? ResolvedEndpoint.USER : ResolvedEndpoint.PROBE) : ResolvedEndpoint.CATALOG);

        // 5) 版本段 → 底层驱动类名
        MucpCatalog.Band band = system.band(endpoint.getVersion());
        result.setVersion(endpoint.getVersion());
        if (band != null) {
            result.setDriverClassName(band.getClassName());
        }

        // 6) MUCP 驱动：显式必须属于该连接器；否则取默认
        MucpCatalog.Driver driver;
        if (notBlank(endpoint.getMucpDriver())) {
            String ref = endpoint.getMucpDriver().trim();
            driver = catalog.driver(ref);
            if (driver == null) {
                driver = catalog.driverByClass(ref);
            }
            if (driver == null) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "端点 " + key + " 指定的 MUCP 驱动不存在: " + ref);
            }
            if (!connectorId.equals(driver.getConnectorId())) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "MUCP 驱动 " + driver.getId() + " 绑定的是 " + driver.getConnectorId()
                                + "，不能用于 " + connectorId);
            }
            result.source("mucpDriver", ResolvedEndpoint.USER);
        } else {
            driver = catalog.defaultDriver(connectorId);
            if (driver == null) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "连接器 " + connectorId + " 没有默认驱动");
            }
            result.source("mucpDriver", ResolvedEndpoint.CATALOG);
        }
        result.setMucpDriverId(driver.getId());

        // 7) 授权类型与凭证
        String auth = first(endpoint.getAuth(), system.getAuth());
        result.setAuth(auth);
        result.source("auth", firstOrigin(endpoint.getAuth(), null, ResolvedEndpoint.CATALOG));
        result.setCredentialRef(endpoint.credentialRef());

        // 8) 首页地址（Web 登录用）
        result.setHomeUrl(first(endpoint.getHomeUrl(), url.raw, defaultHome(protocol, host, port)));
        result.setSubsystem(system.getSubsystem());

        // 9) 邮件发信端点
        MucpConfig.SendRef send = endpoint.getSend();
        if (send != null) {
            result.setSendProtocol(send.getProtocol());
            result.setSendHost(send.getHost());
            result.setSendPort(send.getPort());
        } else if (system.getSend() != null) {
            result.setSendProtocol(system.getSend().getProtocol());
            result.setSendHost(system.getSend().getHost());
            result.setSendPort(system.getSend().getPort());
        }
        return result;
    }

    /**
     * 从已解析的 URL + props 解析端点：提示、覆盖与端口指纹都在这里判定。
     *
     * <p>编排层不再自己 new 一个 {@code EndpointConfig} 再往里搬字段——那份映射
     * 只应存在一处，否则 URL、解析结果、配置三者的字段迟早对不齐。</p>
     */
    public static ResolvedEndpoint resolve(String key, MucpUrl url, Properties props,
                                           MucpCatalog catalog) {
        return resolve(key, from(url, props, catalog), catalog);
    }

    private static MucpConfig.EndpointConfig from(MucpUrl url, Properties props,
                                                  MucpCatalog catalog) {
        MucpConfig.EndpointConfig endpoint = new MucpConfig.EndpointConfig();
        endpoint.setEndpoint(url.getHost());
        endpoint.setPort(url.getPort());
        endpoint.setUrl(url.isMucpScheme() ? url.getRaw() : null);
        endpoint.setProtocol(httpProtocol(url.getHint()));
        if (notBlank(url.getConnectorId())) {
            endpoint.setConnector(url.getConnectorId());
        }
        endpoint.setCredentialRef(first(prop(props, "credential"), prop(props, "credentialRef"),
                url.getCredential()));
        endpoint.setMucpDriver(url.getDriverId());
        endpoint.setAuth(url.getAuth());
        endpoint.setVersion(url.getVersion());

        // 协议位提示：大类=connector，小类=system，驱动 id=直接指定
        String hint = url.getHint();
        if (notBlank(hint) && !notBlank(endpoint.getProtocol())) {
            if (catalog.connector(hint) != null) {
                endpoint.setConnector(hint);
            } else if (catalog.connectorOfSystem(hint) != null) {
                endpoint.setSystem(hint);
            } else if (catalog.driver(hint) != null) {
                endpoint.setMucpDriver(hint);
            }
        }

        if (props != null) {
            String driver = props.getProperty("driver");
            if (notBlank(driver)) {
                endpoint.setMucpDriver(driver);
            }
            String system = notBlank(props.getProperty("systemType"))
                    ? props.getProperty("systemType") : props.getProperty("system");
            if (notBlank(system)) {
                endpoint.setSystem(system);
            }
            String connector = props.getProperty("connector");
            if (notBlank(connector)) {
                endpoint.setConnector(connector);
            }
            String auth = props.getProperty("auth");
            if (notBlank(auth)) {
                endpoint.setAuth(auth);
            }
            String version = props.getProperty("version");
            if (notBlank(version)) {
                endpoint.setVersion(version);
            }
        }
        return endpoint;
    }

    private static String prop(Properties props, String key) {
        return props == null ? null : props.getProperty(key);
    }

    private static String httpProtocol(String hint) {
        return "http".equalsIgnoreCase(hint) || "https".equalsIgnoreCase(hint) ? hint : null;
    }

    private static String defaultHome(String protocol, String host, Integer port) {
        if (!"http".equalsIgnoreCase(protocol) && !"https".equalsIgnoreCase(protocol)) {
            return null;
        }
        boolean standard = ("http".equalsIgnoreCase(protocol) && port == 80)
                || ("https".equalsIgnoreCase(protocol) && port == 443);
        return protocol.toLowerCase() + "://" + host + (standard ? "" : ":" + port);
    }

    private static String keys(MucpCatalog.Connector connector) {
        if (connector == null) {
            return "[]";
        }
        List<String> keys = new ArrayList<String>(connector.getSystems().keySet());
        return keys.toString();
    }

    private static String first(String... values) {
        for (String value : values) {
            if (notBlank(value)) {
                return value;
            }
        }
        return null;
    }

    private static String firstOrigin(String explicit, String second, String catalogOrigin) {
        if (notBlank(explicit)) {
            return ResolvedEndpoint.USER;
        }
        if (notBlank(second)) {
            return ResolvedEndpoint.PROBE;
        }
        return catalogOrigin;
    }

    private static boolean notBlank(String value) {
        return value != null && !value.trim().isEmpty();
    }

    /** URL 拆解：jdbc:mysql://host:3306/db 或 https://host。 */
    private static final class UrlParts {
        private String raw;
        private String protocol;
        private String host;
        private Integer port;

        static UrlParts parse(String url) {
            UrlParts parts = new UrlParts();
            if (url == null || url.trim().isEmpty()) {
                return parts;
            }
            parts.raw = url.trim();
            Matcher jdbc = JDBC.matcher(parts.raw);
            if (jdbc.matches()) {
                parts.protocol = jdbc.group(1);
                parts.host = jdbc.group(2);
                parts.port = parseInt(jdbc.group(3));
                return parts;
            }
            Matcher http = HTTP.matcher(parts.raw);
            if (http.matches()) {
                parts.protocol = http.group(1);
                parts.host = http.group(2);
                parts.port = parseInt(http.group(3));
            }
            return parts;
        }

        private static Integer parseInt(String value) {
            if (value == null || value.trim().isEmpty()) {
                return null;
            }
            try {
                return Integer.valueOf(value.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
    }
}
