package com.omni.framework.mucp.util;

import com.omni.framework.mucp.RuntimeConfig;
import com.omni.framework.mucp.probe.FingerprintRule;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 加载本地测试配置模板；文件缺失时回落到内置默认值（mock 模式开箱即跑）。
 * 覆盖优先级：内置默认值 &lt; 配置文件 &lt; 环境变量 / 系统属性。
 */
public final class YamlConfigLoader {

    private YamlConfigLoader() {
    }

    /**
     * 分层加载：内置默认 &lt; 用户配置文件 &lt; 环境变量/系统属性。
     * 用户文件按 key 覆盖内置默认（endpoints / credentials / fingerprints 同名覆盖）。
     */
    public static RuntimeConfig load(String path) {
        RuntimeConfig config = loadFromClasspath("mucp-default.yml", false);
        config.setConfigPath(path);
        File file = new File(path);
        if (file.isFile()) {
            try {
                loadInto(config, new FileInputStream(file));
            } catch (IOException e) {
                throw new IllegalStateException("读取 MUCP 配置失败: " + path, e);
            }
        }
        applyOverrides(config);
        com.omni.framework.mucp.resolver.ConfigMerger.merge(config);
        config.validate();
        return config;
    }

    /** 加载 classpath 内置默认配置（无本地文件时的开箱即用方案）。 */
    public static RuntimeConfig loadFromClasspath(String resource) {
        RuntimeConfig config = loadFromClasspath(resource, true);
        com.omni.framework.mucp.resolver.ConfigMerger.merge(config);
        config.validate();
        return config;
    }

    private static RuntimeConfig loadFromClasspath(String resource, boolean applyOverrides) {
        RuntimeConfig config = new RuntimeConfig();
        config.setConfigPath("classpath:" + resource);
        InputStream in = YamlConfigLoader.class.getClassLoader().getResourceAsStream(resource);
        if (in == null) {
            throw new IllegalStateException("内置配置不存在: " + resource);
        }
        try {
            loadInto(config, in);
        } catch (IOException e) {
            throw new IllegalStateException("读取内置配置失败: " + resource, e);
        }
        if (applyOverrides) {
            applyOverrides(config);
        }
        return config;
    }

    private static void loadInto(RuntimeConfig config, InputStream in) throws IOException {
        try {
            Object root = new org.yaml.snakeyaml.Yaml().load(in);
            if (root instanceof Map) {
                apply(config, toStringKeyMap(root));
            }
        } finally {
            in.close();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> toStringKeyMap(Object raw) {
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        Map<?, ?> map = (Map<?, ?>) raw;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            result.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        return result;
    }

    private static void apply(RuntimeConfig config, Map<String, Object> root) {
        Map<String, Object> runtime = child(root, "runtime");
        if (!runtime.isEmpty()) {
            Boolean mock = bool(runtime.get("mock"));
            if (mock != null) {
                config.setMock(mock);
            }
            Integer timeout = integer(runtime.get("requestTimeoutMs"));
            if (timeout != null) {
                config.setRequestTimeoutMs(timeout);
            }
            Integer ttl = integer(runtime.get("sessionTtlMinutes"));
            if (ttl != null) {
                config.setSessionTtlMinutes(ttl);
            }
            String mcpServer = str(runtime.get("mcpServer"));
            if (mcpServer != null) {
                config.setMcpServer(mcpServer);
            }
        }

        String signingSecret = str(child(root, "registry").get("signingSecret"));
        if (signingSecret != null) {
            config.setSigningSecret(signingSecret);
        }

        Map<String, Object> endpoints = child(root, "endpoints");
        for (Map.Entry<String, Object> entry : endpoints.entrySet()) {
            Map<String, Object> values = asMap(entry.getValue());
            RuntimeConfig.EndpointConfig ec = new RuntimeConfig.EndpointConfig();
            ec.setEndpoint(str(values.get("endpoint")));
            ec.setPort(integer(values.get("port")));
            ec.setUrl(str(values.get("url")));
            ec.setDriver(str(values.get("driver")));
            ec.setConnector(str(values.get("connector")));
            // 凭证只写一次：credentialRef 优先；credential 在 credentialRef 为空时补位
            ec.setCredentialRef(str(values.get("credentialRef")));
            ec.setCredential(str(values.get("credential")));
            ec.setSystemType(str(values.get("systemType")));
            ec.setHomeUrl(str(values.get("homeUrl")));
            ec.setAuthStrategy(str(values.get("authStrategy")));
            ec.setDriverConfig(str(values.get("driverConfig")));
            config.endpointsForWrite().put(entry.getKey(), ec);
        }

        // 指纹规则：内置默认 + 用户配置按 key 覆盖（list 形式，支持多条）
        Object fpRaw = root.get("fingerprints");
        if (fpRaw instanceof List) {
            applyFingerprints(config, (List<?>) fpRaw);
        }

        // 驱动描述：内置 + 用户配置按 id 覆盖
        Object driversRaw = root.get("drivers");
        if (driversRaw instanceof List) {
            applyDrivers(config, (List<?>) driversRaw);
        }

        // 公共驱动配置：按 id 定义一次，端点引用（driver-configs）
        Object sharedRaw = root.get("driverConfigs");
        if (sharedRaw instanceof List) {
            applyDriverConfigs(config, (List<?>) sharedRaw);
        }

        // 大类驱动：id/class 匹配、无版本、内建兜底（family-drivers）
        Object familyRaw = root.get("familyDrivers");
        if (familyRaw instanceof List) {
            applyFamilyDrivers(config, (List<?>) familyRaw);
        }

        // 授权策略：内置 + 用户配置按 id 覆盖
        Object strategiesRaw = root.get("authStrategies");
        if (strategiesRaw instanceof List) {
            applyAuthStrategies(config, (List<?>) strategiesRaw);
        }

        Map<String, Object> credentials = child(root, "credentials");
        for (Map.Entry<String, Object> entry : credentials.entrySet()) {
            Map<String, Object> values = asMap(entry.getValue());
            RuntimeConfig.CredentialConfig cc = new RuntimeConfig.CredentialConfig();
            cc.setType(str(values.get("type")) == null ? "PASSWORD" : str(values.get("type")));
            cc.setUsername(str(values.get("username")));
            cc.setSecret(str(values.get("secret")));
            config.credentialsForWrite().put(entry.getKey(), cc);
        }
    }

    private static void applyFingerprints(RuntimeConfig config, List<?> items) {
        for (Object item : items) {
            Map<String, Object> values = asMap(item);
            FingerprintRule rule = new FingerprintRule();
            rule.setName(str(values.get("name")));
            rule.setPort(integer(values.get("port")));
            rule.setPortMin(integer(values.get("portMin")));
            rule.setPortMax(integer(values.get("portMax")));
            rule.setSystemType(str(values.get("systemType")));
            rule.setProtocol(str(values.get("protocol")));
            rule.setBannerContains(str(values.get("bannerContains")));
            Integer conf = integer(values.get("confidence"));
            if (conf != null) {
                rule.setConfidence(conf);
            }
            Integer prio = integer(values.get("priority"));
            if (prio != null) {
                rule.setPriority(prio);
            }
            config.fingerprintsForWrite().put(rule.key(), rule);
        }
    }

    private static void applyDrivers(RuntimeConfig config, List<?> items) {
        for (Object item : items) {
            RuntimeConfig.DriverConfig driver = parseDriver(asMap(item));
            if (driver.getId() != null) {
                config.driversForWrite().put(driver.getId(), driver);
            }
        }
    }

    private static void applyDriverConfigs(RuntimeConfig config, List<?> items) {
        for (Object item : items) {
            Map<String, Object> values = asMap(item);
            RuntimeConfig.DriverConfig driver = parseDriver(values);
            if (driver.getId() != null) {
                config.driverConfigsForWrite().put(driver.getId(), driver);
            }
        }
    }

    private static void applyFamilyDrivers(RuntimeConfig config, List<?> items) {
        for (Object item : items) {
            Map<String, Object> values = asMap(item);
            RuntimeConfig.FamilyDriverConfig family = new RuntimeConfig.FamilyDriverConfig();
            family.setId(str(values.get("id")));
            family.setClassName(str(values.get("className")));
            family.setConnectorType(str(values.get("connectorType")));
            family.setAuthStrategy(str(values.get("authStrategy")));
            Integer priority = integer(values.get("priority"));
            if (priority != null) {
                family.setPriority(priority);
            }
            Boolean enabled = bool(values.get("enabled"));
            if (enabled != null) {
                family.setEnabled(enabled);
            }
            if (family.getId() != null) {
                config.familyDriversForWrite().put(family.getId(), family);
            }
        }
    }

    /** 复用驱动解析：driver-configs 与 drivers 共用同一套字段。 */
    private static RuntimeConfig.DriverConfig parseDriver(Map<String, Object> values) {
        RuntimeConfig.DriverConfig driver = new RuntimeConfig.DriverConfig();
        driver.setId(str(values.get("id")));
        driver.setClassName(str(values.get("className")));
        driver.setVersion(str(values.get("version")) == null ? "1.0.0" : str(values.get("version")));
        driver.setDriverClass(str(values.get("driverClass")));
        driver.setDatabaseType(str(values.get("databaseType")));
        driver.setConnectorType(str(values.get("connectorType")));
        String source = str(values.get("source"));
        if (source != null) {
            driver.setSource(source);
        }
        driver.setLocation(str(values.get("location")));
        driver.setSha256(str(values.get("sha256")));
        driver.setSignature(str(values.get("signature")));
        driver.setSystemTypes(strList(values.get("systemTypes")));
        driver.setProtocols(strList(values.get("protocols")));
        Integer priority = integer(values.get("priority"));
        if (priority != null) {
            driver.setPriority(priority);
        }
        Boolean enabled = bool(values.get("enabled"));
        if (enabled != null) {
            driver.setEnabled(enabled);
        }
        driver.setAuthStrategy(str(values.get("authStrategy")));
        driver.setQuery(str(values.get("query")));
        driver.setJdbcDriver(str(values.get("jdbcDriver")));
        driver.setUsername(str(values.get("username")));
        driver.setPassword(str(values.get("password")));
        driver.setOptions(strMap(values.get("options")));
        return driver;
    }

    private static void applyAuthStrategies(RuntimeConfig config, List<?> items) {
        for (Object item : items) {
            Map<String, Object> values = asMap(item);
            RuntimeConfig.AuthStrategyConfig strategy = new RuntimeConfig.AuthStrategyConfig();
            strategy.setId(str(values.get("id")));
            strategy.setClassName(str(values.get("className")));
            strategy.setDescription(str(values.get("description")));
            if (strategy.getId() != null) {
                config.authStrategiesForWrite().put(strategy.getId(), strategy);
            }
        }
    }

    private static Map<String, String> strMap(Object value) {
        Map<String, String> result = new LinkedHashMap<String, String>();
        if (value instanceof Map) {
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                String key = str(entry.getKey());
                String val = str(entry.getValue());
                if (key != null && val != null) {
                    result.put(key, val);
                }
            }
        }
        return result;
    }

    private static List<String> strList(Object value) {
        List<String> result = new ArrayList<String>();
        if (value instanceof List) {
            for (Object item : (List<?>) value) {
                String text = str(item);
                if (text != null) {
                    result.add(text);
                }
            }
        } else if (value != null) {
            String text = str(value);
            if (text != null) {
                result.add(text);
            }
        }
        return result;
    }

    private static void applyOverrides(RuntimeConfig config) {
        String mock = firstNonBlank(System.getenv("MUCP_MOCK"), System.getProperty("mucp.mock"));
        if (mock != null) {
            config.setMock(Boolean.parseBoolean(mock));
        }
        String secret = firstNonBlank(System.getenv("MUCP_SIGNING_SECRET"),
                System.getProperty("mucp.signing.secret"));
        if (secret != null) {
            config.setSigningSecret(secret);
        }
        String mcpServer = firstNonBlank(System.getenv("MUCP_MCP_SERVER"),
                System.getProperty("mucp.mcp.server"));
        if (mcpServer != null) {
            config.setMcpServer(mcpServer);
        }
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.trim().isEmpty()) {
            return a.trim();
        }
        if (b != null && !b.trim().isEmpty()) {
            return b.trim();
        }
        return null;
    }

    private static Map<String, Object> child(Map<String, Object> parent, String key) {
        Object value = parent.get(key);
        return value instanceof Map ? toStringKeyMap(value) : new LinkedHashMap<String, Object>();
    }

    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map ? toStringKeyMap(value) : new LinkedHashMap<String, Object>();
    }

    private static String str(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    private static Integer integer(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        try {
            return Integer.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Boolean bool(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        return Boolean.valueOf(String.valueOf(value).trim());
    }
}
