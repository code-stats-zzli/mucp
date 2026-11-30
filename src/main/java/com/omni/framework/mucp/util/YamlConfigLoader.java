package com.omni.framework.mucp.util;

import com.omni.framework.mucp.RuntimeConfig;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 加载本地测试配置模板；文件缺失时回落到内置默认值（mock 模式开箱即跑）。
 * 覆盖优先级：内置默认值 &lt; 配置文件 &lt; 环境变量 / 系统属性。
 */
public final class YamlConfigLoader {

    private YamlConfigLoader() {
    }

    public static RuntimeConfig load(String path) {
        RuntimeConfig config = new RuntimeConfig();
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
        config.validate();
        return config;
    }

    /** 加载 classpath 内置默认配置（无本地文件时的开箱即用方案）。 */
    public static RuntimeConfig loadFromClasspath(String resource) {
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
        applyOverrides(config);
        config.validate();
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
            ec.setConnector(str(values.get("connector")));
            ec.setCredentialRef(str(values.get("credentialRef")));
            ec.setSystemType(str(values.get("systemType")));
            ec.setHomeUrl(str(values.get("homeUrl")));
            config.endpointsForWrite().put(entry.getKey(), ec);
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
