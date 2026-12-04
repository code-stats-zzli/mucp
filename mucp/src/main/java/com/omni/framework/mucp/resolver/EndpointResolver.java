package com.omni.framework.mucp.resolver;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.catalog.Fingerprints;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.spec.EndpointSpec;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 解析（T2）：{@code (EndpointSpec, MucpCatalog) → EndpointFacts}，纯函数，无 IO、无网络、无探测。
 *
 * <p>判定顺序逐字段独立：{@code 用户显式 > 端点指纹 > 目录默认 > 连接器默认型号}。
 * 结束后三个必填字段（connector / system / driver）必须齐全，否则启动期报错并给出候选，
 * 不把歧义留到运行期。</p>
 *
 * <p>不访问驱动、不发网络请求——探测是下一步 {@code PROBE} 的事。</p>
 */
public final class EndpointResolver {

    private EndpointResolver() {
    }

    /** 启动期批量解析：配置里的每个端点只在这里算一次。 */
    public static MucpConfig resolveAll(MucpConfig config) {
        Map<String, EndpointFacts> facts = config.factsForWrite();
        facts.clear();
        for (Map.Entry<String, MucpConfig.EndpointConfig> entry : config.getEndpoints().entrySet()) {
            facts.put(entry.getKey(), resolve(entry.getKey(), entry.getValue(), config.getCatalog()));
        }
        return config;
    }

    private static EndpointFacts resolve(String key, MucpConfig.EndpointConfig endpoint,
                                         MucpCatalog catalog) {
        return resolve(EndpointSpec.of(key, endpoint), catalog);
    }

    public static EndpointFacts resolve(EndpointSpec spec, MucpCatalog catalog) {
        if (spec == null) {
            throw new MucpException(MucpErrorCode.MUCP_URL_INVALID, "端点规格不能为空");
        }
        if (catalog == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "端点 " + spec.key() + " 解析时目录为空");
        }
        EndpointFacts facts = new EndpointFacts();
        String key = spec.key();
        facts.set("key", key, null);

        Integer port = spec.port();
        Fingerprints.PortRule rule = port == null ? null : catalog.fingerprints().portRule(port);
        Map<Integer, MucpCatalog.PortBinding> index = catalog.portIndex();
        MucpCatalog.PortBinding binding = port == null ? null : index.get(port);

        // 0) 认得出但没建模的服务：用户没显式声明型号时直接给明确提示，不要瞎猜
        String unsupported = port == null ? null : catalog.fingerprints().unsupportedHint(port);
        if (unsupported != null && blank(spec.systemKey()) && blank(spec.connectorId())) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "端点 " + key + " 的端口 " + port + " 识别为未支持服务：" + unsupported);
        }

        // 1) 连接器：显式 > 提示位 > 型号归属 > 指纹规则 > 端口索引
        String connectorId = null;
        String connectorOrigin = EndpointFacts.USER;
        if (!blank(spec.connectorId())) {
            connectorId = spec.connectorId();
        } else if (!blank(spec.systemKey())) {
            connectorId = catalog.connectorOfSystem(spec.systemKey());
            if (connectorId == null) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "端点 " + key + " 的型号 " + spec.systemKey() + " 不属于任何连接器");
            }
            connectorOrigin = EndpointFacts.CATALOG;
        } else if (fromHint(spec.hint(), catalog) != null) {
            String hinted = fromHint(spec.hint(), catalog);
            connectorId = hinted;
            connectorOrigin = EndpointFacts.USER;
        } else if (rule != null && !blank(rule.getConnector())) {
            connectorId = rule.getConnector();
            connectorOrigin = EndpointFacts.PROBE;
        } else if (rule != null && !blank(rule.getSystem())) {
            connectorId = catalog.connectorOfSystem(rule.getSystem());
            connectorOrigin = EndpointFacts.PROBE;
        } else if (binding != null) {
            connectorId = binding.getConnectorId();
            connectorOrigin = EndpointFacts.PROBE;
        }
        if (connectorId == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "端点 " + key + " 无法判定连接器：请指定 connector 或 system，"
                            + "或确认端口 " + port + " 在目录中");
        }
        if (catalog.connector(connectorId) == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "端点 " + key + " 指定的连接器不存在: " + connectorId);
        }
        facts.set("connector", connectorId, connectorOrigin);

        // 2) 型号：显式 > 提示位 > 指纹规则 > 端口索引 > 连接器默认
        String systemKey = null;
        String systemOrigin = EndpointFacts.USER;
        if (!blank(spec.systemKey())) {
            systemKey = spec.systemKey();
        } else if (!blank(spec.hint()) && catalog.system(connectorId, spec.hint()) != null) {
            systemKey = spec.hint();
        } else if (rule != null && !blank(rule.getSystem())
                && connectorId.equals(catalog.connectorOfSystem(rule.getSystem()))) {
            systemKey = rule.getSystem();
            systemOrigin = EndpointFacts.PROBE;
        } else if (binding != null && connectorId.equals(binding.getConnectorId())) {
            systemKey = binding.getSystemKey();
            systemOrigin = EndpointFacts.PROBE;
        }
        if (systemKey == null) {
            systemKey = catalog.defaultSystem(connectorId);
            systemOrigin = EndpointFacts.CATALOG;
        }
        MucpCatalog.System system = catalog.system(connectorId, systemKey);
        if (system == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "连接器 " + connectorId + " 下没有型号 " + systemKey
                            + "，可用型号: " + candidateSystems(catalog, connectorId));
        }
        facts.set("system", systemKey, systemOrigin);
        facts.set("protocol", system.getProtocol(), EndpointFacts.CATALOG);

        if (unsupported != null && !EndpointFacts.USER.equals(systemOrigin)) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "端点 " + key + " 的端口 " + port + " 识别为未支持服务：" + unsupported);
        }

        // 3) 地址与端口
        String host = first(spec.host(), system.getHost());
        if (host == null) {
            throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                    "端点 " + key + " 缺少 host（型号 " + systemKey + " 没有默认地址）");
        }
        Integer resolvedPort = port;
        if (resolvedPort == null && !system.getPorts().isEmpty()) {
            resolvedPort = system.getPorts().get(0);
        }
        if (resolvedPort == null) {
            throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                    "端点 " + key + " 缺少 port（型号 " + systemKey + " 没有默认端口）");
        }
        if (resolvedPort < 1 || resolvedPort > 65535) {
            throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                    "端点 " + key + " 的端口越界: " + resolvedPort);
        }
        facts.set("host", host, blank(spec.host()) ? EndpointFacts.CATALOG : EndpointFacts.USER);
        facts.setPort(resolvedPort, port != null ? EndpointFacts.USER : EndpointFacts.CATALOG);
        if (!blank(spec.path())) {
            facts.set("path", spec.path(), EndpointFacts.USER);
        }

        // 4) 版本段 → 底层驱动类名
        if (!blank(spec.version())) {
            facts.set("version", spec.version(), EndpointFacts.USER);
        }
        MucpCatalog.Band band = system.band(spec.version());
        if (band != null) {
            facts.set("driverClass", band.getClassName(), EndpointFacts.CATALOG);
        }

        // 5) MUCP 驱动：显式必须属于该连接器；否则取默认
        MucpCatalog.Driver driver;
        if (!blank(spec.driverId())) {
            driver = catalog.driver(spec.driverId());
            if (driver == null) {
                driver = catalog.driverByClass(spec.driverId());
            }
            if (driver == null) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "端点 " + key + " 指定的 MUCP 驱动不存在: " + spec.driverId());
            }
            if (!connectorId.equals(driver.getConnectorId())) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "MUCP 驱动 " + driver.getId() + " 绑定的是 " + driver.getConnectorId()
                                + "，不能用于 " + connectorId);
            }
            facts.set("driver", driver.getId(), EndpointFacts.USER);
        } else {
            driver = catalog.defaultDriver(connectorId);
            if (driver == null) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "连接器 " + connectorId + " 没有默认驱动");
            }
            facts.set("driver", driver.getId(), EndpointFacts.CATALOG);
        }

        // 6) 授权类型与凭证坐标（凭证值不进来）
        String auth = first(spec.auth(), system.getAuth());
        facts.set("auth", auth, blank(spec.auth()) ? EndpointFacts.CATALOG : EndpointFacts.USER);
        facts.set("credential", spec.credentialRef(), EndpointFacts.USER);

        // 7) 首页地址（Web 登录用）与业务参数
        String home = first(spec.homeUrl(),
                EndpointFacts.defaultHome(system.getProtocol(), host, resolvedPort));
        facts.set("homeUrl", home,
                blank(spec.homeUrl()) ? EndpointFacts.CATALOG : EndpointFacts.USER);
        facts.putParams(spec.params());
        return facts;
    }

    /** 提示位：{@code mucp:<hint>//...} 里的大类 / 小类 / 驱动 id，只用于连接器定位。 */
    private static String fromHint(String hint, MucpCatalog catalog) {
        if (blank(hint)) {
            return null;
        }
        if (catalog.connector(hint) != null) {
            return hint;
        }
        if (catalog.connectorOfSystem(hint) != null) {
            return catalog.connectorOfSystem(hint);
        }
        if (catalog.driver(hint) != null) {
            return catalog.driver(hint).getConnectorId();
        }
        return null;
    }

    private static String candidateSystems(MucpCatalog catalog, String connectorId) {
        MucpCatalog.Connector connector = catalog.connector(connectorId);
        return connector == null ? "[]" : new ArrayList<String>(connector.getSystems().keySet()).toString();
    }

    private static String first(String value, String fallback) {
        return blank(value) ? fallback : value.trim();
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }

    /** 诊断：某端点在目录中的候选型号（错误信息与接口共用）。 */
    public static List<String> systemsOf(MucpCatalog catalog, String connectorId) {
        MucpCatalog.Connector connector = catalog == null ? null : catalog.connector(connectorId);
        return connector == null ? new ArrayList<String>()
                : new ArrayList<String>(connector.getSystems().keySet());
    }
}
