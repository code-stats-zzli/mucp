package com.omni.framework.mucp.resolver;

import com.omni.framework.mucp.RuntimeConfig;
import com.omni.framework.mucp.profile.BuiltinProfiles;
import com.omni.framework.mucp.probe.FingerprintRule;
import com.omni.framework.mucp.probe.FingerprintTable;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 端点推断引擎：把"用户少输入"落到配置合并上。
 *
 * <p>三层就近覆盖（低 → 高）：
 * <ol>
 *   <li>内置小类档案 {@link BuiltinProfiles}：常见系统的端口/协议/大类/小类驱动/认证；</li>
 *   <li>公共配置 driver-configs + 大类驱动 family-drivers：按 id 定义一次，端点引用；</li>
 *   <li>端点自身字段：只写差异项，显式值优先。</li>
 * </ol>
 * 推断链：名字/URL → 小类 systemType → 大类连接器 → 大类驱动（内建兜底）
 * → 小类驱动的 className@version → 认证方式。</p>
 *
 * <p>解析结果写回 EndpointConfig 的空字段（就地补全），使下游 connect 链路无需感知
 * "用户到底写了多少"，永远看到完整配置。</p>
 */
public final class EndpointResolver {

    private static final Pattern JDBC_PATTERN =
            Pattern.compile("^jdbc:([a-z0-9]+)://([^:/]+)(?::(\\d+))?(?:/.*)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern URL_PATTERN =
            Pattern.compile("^(https?)://([^:/]+)(?::(\\d+))?(?:/.*)?$", Pattern.CASE_INSENSITIVE);

    private EndpointResolver() {
    }

    /**
     * 对每个端点做深度合并补全。就地写回空字段，返回同一份 config 便于链式调用。
     */
    public static RuntimeConfig resolveAll(RuntimeConfig config) {
        FingerprintTable fingerprints = FingerprintTable.defaults();
        fingerprints.addAll(config.getFingerprints());
        for (Map.Entry<String, RuntimeConfig.EndpointConfig> entry : config.endpointsForWrite().entrySet()) {
            String key = entry.getKey();
            RuntimeConfig.EndpointConfig ec = entry.getValue();
            if (ec == null) {
                continue;
            }
            resolveOne(key, ec, config, fingerprints);
        }
        return config;
    }

    private static void resolveOne(String key, RuntimeConfig.EndpointConfig ec,
                                   RuntimeConfig config, FingerprintTable fingerprints) {
        // 1) URL 解析：把 host/port/协议从 url 里拆出来（显式字段优先）
        String urlHost = null;
        Integer urlPort = null;
        String urlProtocol = null;
        String rawUrl = first(ec.getUrl(), resolveHomeUrl(ec));
        if (rawUrl != null) {
            Matcher jdbc = JDBC_PATTERN.matcher(rawUrl);
            Matcher http = URL_PATTERN.matcher(rawUrl);
            if (jdbc.matches()) {
                urlProtocol = jdbc.group(1);
                urlHost = jdbc.group(2);
                urlPort = parseInt(jdbc.group(3));
            } else if (http.matches()) {
                urlProtocol = http.group(1);
                urlHost = http.group(2);
                urlPort = parseInt(http.group(3));
            }
        }

        // 2) 小类 systemType：显式 > URL 方言 > 端点名 > 端口指纹
        String systemType = first(ec.getSystemType(), detectSystemType(rawUrl),
                detectSystemTypeFromKey(key));
        BuiltinProfiles.Profile profile = BuiltinProfiles.of(systemType);
        if (profile == null) {
            int port = ec.getPort() != null ? ec.getPort()
                    : (urlPort != null ? urlPort : -1);
            if (port > 0) {
                profile = BuiltinProfiles.byPort(port);
                if (profile != null) {
                    systemType = profile.getSystemType();
                }
            }
        }
        if (systemType != null && profile == null) {
            profile = BuiltinProfiles.of(systemType);
        }

        // 3) 地址补全：显式 > URL > 档案默认域名 > 端口指纹
        String host = first(ec.getEndpoint(), urlHost, profile == null ? null : profile.getDefaultHost());
        Integer port = first(ec.getPort(), urlPort, profile == null ? null : Integer.valueOf(profile.getPort()));
        if (host == null && port != null) {
            FingerprintRule rule = fingerprints.match(port);
            if (rule != null && rule.getSystemType() != null) {
                BuiltinProfiles.Profile byFingerprint = BuiltinProfiles.of(rule.getSystemType());
                if (byFingerprint != null) {
                    profile = byFingerprint;
                    systemType = byFingerprint.getSystemType();
                    host = byFingerprint.getDefaultHost();
                }
            }
        }
        ec.setSystemType(systemType);
        if (host != null) {
            ec.setEndpoint(host);
        }
        if (port != null) {
            ec.setPort(port);
        }
        if (ec.getHomeUrl() == null) {
            ec.setHomeUrl(first(rawUrl, profile == null ? null : profile.getHomeUrl()));
        }

        // 4) 公共驱动配置引用：端点 driverConfig → 应用共享的 className@version/驱动类/认证
        RuntimeConfig.DriverConfig shared = ec.getDriverConfig() == null ? null
                : config.getDriverConfigs().get(ec.getDriverConfig());
        if (shared != null) {
            applySharedConfig(ec, shared);
        }

        // 5) 大类驱动：端点未显式指定 driver 时，取"小类 → 大类 → 大类驱动 id"
        //    大类驱动靠 id/class 匹配、无版本；没配则用内建兜底（id 即内建驱动 id）。
        if (ec.driverRef() == null) {
            String familyDriverId = resolveFamilyDriverId(profile, systemType, config);
            if (familyDriverId != null) {
                ec.setDriver(familyDriverId);
            }
        }

        // 6) 认证方式：endpoint.authStrategy 只承载"用户显式覆盖"。
        //    默认策略由驱动描述符携带（可被编程式自定义覆盖）；档案默认在
        //    DefaultMucpRuntime.buildConnectorConfig 里作为最后兜底，避免
        //    配置补全把驱动侧的策略覆盖掉。
    }

    /** 小类 → 大类 → 大类驱动 id。配置里若有 family-drivers 覆盖则用它，否则用档案内置 id。 */
    private static String resolveFamilyDriverId(BuiltinProfiles.Profile profile, String systemType,
                                                RuntimeConfig config) {
        String family = profile == null
                ? com.omni.framework.mucp.probe.SystemTypeFamily.familyOf(systemType)
                : profile.getFamily();
        if (family == null && profile != null) {
            family = profile.getFamily();
        }
        if (family == null) {
            return null;
        }
        RuntimeConfig.FamilyDriverConfig override = config.getFamilyDrivers().get(family);
        if (override != null && override.isEnabled() && override.getId() != null) {
            return override.getId();
        }
        return profile == null ? family + "-driver" : profile.getFamilyDriverId();
    }

    /** 公共配置覆盖内置档案：端点引用公共配置 id 时只覆盖 driver 引用；认证等由驱动侧承载。 */
    private static void applySharedConfig(RuntimeConfig.EndpointConfig ec, RuntimeConfig.DriverConfig shared) {
        if (ec.driverRef() == null && shared.getId() != null) {
            ec.setDriver(shared.getId());
        }
    }

    /** 端点 key 即小类名：mail_163 / mysql_local / ssh_local / github 等都能推断。 */
    private static String detectSystemTypeFromKey(String key) {
        if (key == null) {
            return null;
        }
        String lower = key.toLowerCase(Locale.ROOT);
        if (BuiltinProfiles.of(lower) != null) {
            return lower;
        }
        if (lower.contains("github")) return "github";
        if (lower.contains("gitee")) return "gitee";
        if (lower.contains("gitlab")) return "gitlab";
        if (lower.contains("163")) return "163";
        if (lower.contains("qq")) return "qq-mail";
        if (lower.contains("gmail")) return "gmail";
        if (lower.contains("outlook") || lower.contains("exchange")) return "outlook";
        if (lower.contains("mysql") || lower.contains("mariadb")) return "mysql";
        if (lower.contains("postgres") || lower.contains("_pg")) return "postgresql";
        if (lower.contains("oracle")) return "oracle";
        if (lower.contains("sqlserver") || lower.contains("mssql")) return "sqlserver";
        if (lower.contains("ssh") || lower.contains("linux") || lower.contains("unix")) return "ssh";
        if (lower.contains("mail") || lower.contains("smtp") || lower.contains("imap")) return "mail";
        // 去掉常见后缀后再查档案，如 "github-prod" → "github"
        int dash = lower.lastIndexOf('_');
        if (dash > 0 && BuiltinProfiles.of(lower.substring(0, dash)) != null) {
            return lower.substring(0, dash);
        }
        return null;
    }

    private static String detectSystemType(String rawUrl) {
        if (rawUrl == null) {
            return null;
        }
        String lower = rawUrl.toLowerCase(Locale.ROOT);
        if (lower.contains("github")) return "github";
        if (lower.contains("gitee")) return "gitee";
        if (lower.contains("gitlab")) return "gitlab";
        if (lower.contains("163")) return "163";
        if (lower.contains("qq.com")) return "qq-mail";
        if (lower.contains("gmail")) return "gmail";
        if (lower.contains("outlook") || lower.contains("office365")) return "outlook";
        if (lower.startsWith("jdbc:mysql") || lower.startsWith("jdbc:mariadb")) return "mysql";
        if (lower.startsWith("jdbc:postgresql")) return "postgresql";
        if (lower.startsWith("jdbc:oracle")) return "oracle";
        if (lower.startsWith("jdbc:sqlserver")) return "sqlserver";
        return null;
    }

    private static String resolveHomeUrl(RuntimeConfig.EndpointConfig ec) {
        // 兼容旧字段：endpoint + port 拼出 homeUrl 候选，帮助推断协议
        if (ec.getHomeUrl() != null || ec.getEndpoint() == null) {
            return ec.getHomeUrl();
        }
        if (ec.getPort() != null && (ec.getPort() == 80 || ec.getPort() == 443
                || ec.getPort() == 8080 || ec.getPort() == 8088)) {
            String scheme = ec.getPort() == 443 ? "https" : "http";
            return scheme + "://" + ec.getEndpoint();
        }
        return null;
    }

    private static String first(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) {
                return value;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static <T> T first(T a, T b, T c) {
        if (a != null) return a;
        if (b != null) return b;
        return c;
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
