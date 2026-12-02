package com.omni.framework.mucp.util;

import com.omni.framework.mucp.RuntimeConfig;
import com.omni.framework.mucp.catalog.CatalogLoader;
import com.omni.framework.mucp.resolver.EndpointResolver;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 加载配置：内置目录 + 用户文件 + 环境变量，最后统一解析端点。
 *
 * <p>低 → 高：{@code classpath:mucp-default.yml} &lt; 用户文件 &lt; 环境变量。
 * 目录段（connectors / mucpDrivers / authStrategies / fingerprints）按 id 或 key 覆盖，
 * 端点与凭证按 key 覆盖。</p>
 *
 * <p>三段式：{@link #loadBase} 读底层 → {@link #applyRaw} 覆盖上层（可多次）→
 * {@link #finish} 校验并解析端点。Spring Boot starter 也走同一条路，
 * 只是上层数据来自 Environment 而不是文件。</p>
 */
public final class YamlConfigLoader {

    public static final String BUILTIN_CATALOG = "mucp-default.yml";

    private YamlConfigLoader() {
    }

    /** 命令行 / 独立运行：内置目录打底，再用文件覆盖。 */
    public static RuntimeConfig load(String path) {
        RuntimeConfig config = loadBase("classpath:" + BUILTIN_CATALOG);
        if (path != null && !path.trim().isEmpty()) {
            File file = new File(path.trim());
            if (file.isFile()) {
                try {
                    loadInto(config, new FileInputStream(file));
                } catch (IOException e) {
                    throw new IllegalStateException("读取 MUCP 配置失败: " + path, e);
                }
            }
            config.setConfigPath(path);
        }
        applyOverrides(config);
        return finish(config);
    }

    public static RuntimeConfig loadFromClasspath(String resource) {
        RuntimeConfig config = loadBase("classpath:" + resource);
        applyOverrides(config);
        return finish(config);
    }

    /** 只读基础配置，不做校验与端点解析：留给上层继续覆盖。 */
    public static RuntimeConfig loadBase(String source) {
        RuntimeConfig config = new RuntimeConfig();
        if (source == null || source.trim().isEmpty()) {
            config.setConfigPath("none");
            return config;
        }
        String value = source.trim();
        if (value.startsWith("classpath:")) {
            String resource = value.substring("classpath:".length());
            config.setConfigPath(value);
            InputStream in = YamlConfigLoader.class.getClassLoader().getResourceAsStream(resource);
            if (in == null) {
                throw new IllegalStateException("内置配置不存在: " + resource);
            }
            try {
                loadInto(config, in);
            } catch (IOException e) {
                throw new IllegalStateException("读取内置配置失败: " + resource, e);
            }
            return config;
        }
        String path = value.startsWith("file:") ? value.substring("file:".length()) : value;
        config.setConfigPath(value);
        File file = new File(path);
        if (file.isFile()) {
            try {
                loadInto(config, new FileInputStream(file));
            } catch (IOException e) {
                throw new IllegalStateException("读取 MUCP 配置失败: " + path, e);
            }
        }
        return config;
    }

    /** 收尾：授权策略视图 → 校验 → 端点解析。 */
    public static RuntimeConfig finish(RuntimeConfig config) {
        config.refreshAuthStrategies();
        config.validate();
        EndpointResolver.resolveAll(config);
        return config;
    }

    private static void loadInto(RuntimeConfig config, InputStream in) throws IOException {
        try {
            Object root = new org.yaml.snakeyaml.Yaml().load(in);
            if (root instanceof Map) {
                applyRaw(config, toStringKeyMap(root));
            }
        } finally {
            in.close();
        }
    }

    /** 上层覆盖入口：一份 YAML 结构（文件或 Spring Environment 里的 mucp.* 树）。 */
    public static void applyRaw(RuntimeConfig config, Map<String, Object> root) {
        Map<String, Object> runtime = child(root, "runtime");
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
        String signingSecret = str(child(root, "registry").get("signingSecret"));
        if (signingSecret != null) {
            config.setSigningSecret(signingSecret);
        }

        CatalogLoader.mergeInto(config.getCatalog(), root);

        for (Map.Entry<String, Object> entry : child(root, "endpoints").entrySet()) {
            RuntimeConfig.EndpointConfig incoming = endpoint(asMap(entry.getValue()));
            RuntimeConfig.EndpointConfig existing = config.endpointsForWrite().get(entry.getKey());
            config.endpointsForWrite().put(entry.getKey(),
                    existing == null ? incoming : mergeEndpoint(existing, incoming));
        }

        for (Map.Entry<String, Object> entry : child(root, "credentials").entrySet()) {
            Map<String, Object> values = asMap(entry.getValue());
            RuntimeConfig.CredentialConfig existing = config.credentialsForWrite().get(entry.getKey());
            RuntimeConfig.CredentialConfig credential = existing == null
                    ? new RuntimeConfig.CredentialConfig() : existing;
            String type = str(values.get("type"));
            if (type != null) {
                credential.setType(type);
            }
            String username = str(values.get("username"));
            if (username != null) {
                credential.setUsername(username);
            }
            String secret = str(values.get("secret"));
            if (secret != null) {
                credential.setSecret(secret);
            }
            config.credentialsForWrite().put(entry.getKey(), credential);
        }
    }

    /** 端点逐字段覆盖：上层没写的字段保留下层值，不会被整条冲掉。 */
    private static RuntimeConfig.EndpointConfig mergeEndpoint(RuntimeConfig.EndpointConfig base,
                                                             RuntimeConfig.EndpointConfig other) {
        if (other.getConnector() != null) {
            base.setConnector(other.getConnector());
        }
        if (other.getSystem() != null) {
            base.setSystem(other.getSystem());
        }
        if (other.getVersion() != null) {
            base.setVersion(other.getVersion());
        }
        if (other.getEndpoint() != null) {
            base.setEndpoint(other.getEndpoint());
        }
        if (other.getPort() != null) {
            base.setPort(other.getPort());
        }
        if (other.getUrl() != null) {
            base.setUrl(other.getUrl());
        }
        if (other.getProtocol() != null) {
            base.setProtocol(other.getProtocol());
        }
        if (other.getAuth() != null) {
            base.setAuth(other.getAuth());
        }
        if (other.getMucpDriver() != null) {
            base.setMucpDriver(other.getMucpDriver());
        }
        if (other.getCredentialRef() != null) {
            base.setCredentialRef(other.getCredentialRef());
        }
        if (other.getCredential() != null) {
            base.setCredential(other.getCredential());
        }
        if (other.getHomeUrl() != null) {
            base.setHomeUrl(other.getHomeUrl());
        }
        if (other.getSend() != null) {
            base.setSend(other.getSend());
        }
        return base;
    }

    private static RuntimeConfig.EndpointConfig endpoint(Map<String, Object> values) {
        RuntimeConfig.EndpointConfig endpoint = new RuntimeConfig.EndpointConfig();
        endpoint.setConnector(str(values.get("connector")));
        endpoint.setSystem(str(values.get("system")));
        endpoint.setVersion(str(values.get("version")));
        String host = str(values.get("host"));
        endpoint.setEndpoint(host == null ? str(values.get("endpoint")) : host);
        endpoint.setPort(integer(values.get("port")));
        endpoint.setUrl(str(values.get("url")));
        endpoint.setProtocol(str(values.get("protocol")));
        endpoint.setAuth(str(values.get("auth")));
        String driver = str(values.get("mucpDriver"));
        endpoint.setMucpDriver(driver == null ? str(values.get("mucp-driver")) : driver);
        endpoint.setCredential(str(values.get("credential")));
        endpoint.setCredentialRef(str(values.get("credentialRef")));
        endpoint.setHomeUrl(str(values.get("homeUrl")));
        Map<String, Object> send = child(values, "send");
        if (!send.isEmpty()) {
            RuntimeConfig.SendRef sendRef = new RuntimeConfig.SendRef();
            sendRef.setProtocol(str(send.get("protocol")));
            sendRef.setHost(str(send.get("host")));
            sendRef.setPort(integer(send.get("port")));
            endpoint.setSend(sendRef);
        }
        return endpoint;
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

    @SuppressWarnings("unchecked")
    private static Map<String, Object> toStringKeyMap(Object raw) {
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        for (Map.Entry<?, ?> entry : ((Map<?, ?>) raw).entrySet()) {
            result.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        return result;
    }

    private static Map<String, Object> child(Map<String, Object> parent, String key) {
        return asMap(parent.get(key));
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
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        if (value == null) {
            return null;
        }
        try {
            return Integer.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Boolean bool(Object value) {
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        if (value == null) {
            return null;
        }
        return Boolean.valueOf(String.valueOf(value).trim());
    }
}
