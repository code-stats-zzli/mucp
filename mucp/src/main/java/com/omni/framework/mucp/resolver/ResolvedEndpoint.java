package com.omni.framework.mucp.resolver;

import com.omni.framework.mucp.url.MucpUrl;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 端点解析结果：每个字段的生效值 + 它来自哪一层（user / probe / catalog）。
 *
 * <p>下游 connect 只看这里，不再重复推断；诊断接口直接输出 sources，
 * 能一眼看出"这个驱动是谁给的"。</p>
 */
public class ResolvedEndpoint {

    public static final String USER = "user";
    public static final String PROBE = "probe";
    public static final String CATALOG = "catalog";

    private String key;
    private String connectorId;
    private String systemKey;
    private String protocol;
    private String host;
    private Integer port;
    private String version;
    private String auth;
    private String mucpDriverId;
    private String driverClassName;
    private String credentialRef;
    private String homeUrl;
    private String subsystem;
    private String sendProtocol;
    private String sendHost;
    private Integer sendPort;
    private final Map<String, String> sources = new LinkedHashMap<String, String>();

    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        map.put("key", key);
        map.put("connector", connectorId);
        map.put("system", systemKey);
        map.put("protocol", protocol);
        map.put("host", host);
        map.put("port", port);
        map.put("version", version);
        map.put("auth", auth);
        map.put("mucpDriver", mucpDriverId);
        map.put("driverClass", driverClassName);
        map.put("credential", credentialRef);
        map.put("sources", new LinkedHashMap<String, String>(sources));
        if (sendHost != null) {
            Map<String, Object> send = new LinkedHashMap<String, Object>();
            send.put("protocol", sendProtocol);
            send.put("host", sendHost);
            send.put("port", sendPort);
            map.put("send", send);
        }
        return map;
    }

    public void source(String field, String origin) {
        sources.put(field, origin);
    }

    /**
     * 解析结果 → 连接 URL：这是"解析结果怎么变成传输格式"的唯一出口。
     *
     * <p>上层 Main / Controller / Service / 测试原先各自拼一遍 URL 并按 props 传
     * 驱动、认证、凭证，四处实现互相对不齐且有损。现在只有这一个方法，字段一次性带全。</p>
     *
     * <p>返回的 URL 已经包含 connector / system / driver / version / auth / credential /
     * homeUrl，{@code MucpConnectorBuilder} 可以直接进入 PROBE，不必再解析一次。</p>
     */
    public MucpUrl toUrl() {
        Map<String, String> params = new LinkedHashMap<String, String>();
        if (driverClassName != null && !driverClassName.trim().isEmpty()) {
            params.put("driverClass", driverClassName);
        }
        return MucpUrl.of(host, port, subsystem, systemKey, params)
                .withResolved(connectorId, systemKey, mucpDriverId, version,
                        credentialRef, auth, homeUrl);
    }

    public String getKey() { return key; }
    public void setKey(String key) { this.key = key; }

    public String getConnectorId() { return connectorId; }
    public void setConnectorId(String connectorId) { this.connectorId = connectorId; }

    public String getSystemKey() { return systemKey; }
    public void setSystemKey(String systemKey) { this.systemKey = systemKey; }

    public String getProtocol() { return protocol; }
    public void setProtocol(String protocol) { this.protocol = protocol; }

    public String getHost() { return host; }
    public void setHost(String host) { this.host = host; }

    public Integer getPort() { return port; }
    public void setPort(Integer port) { this.port = port; }

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }

    public String getAuth() { return auth; }
    public void setAuth(String auth) { this.auth = auth; }

    public String getMucpDriverId() { return mucpDriverId; }
    public void setMucpDriverId(String mucpDriverId) { this.mucpDriverId = mucpDriverId; }

    public String getDriverClassName() { return driverClassName; }
    public void setDriverClassName(String driverClassName) { this.driverClassName = driverClassName; }

    public String getCredentialRef() { return credentialRef; }
    public void setCredentialRef(String credentialRef) { this.credentialRef = credentialRef; }

    public String getHomeUrl() { return homeUrl; }
    public void setHomeUrl(String homeUrl) { this.homeUrl = homeUrl; }

    public String getSubsystem() { return subsystem; }
    public void setSubsystem(String subsystem) { this.subsystem = subsystem; }

    public String getSendProtocol() { return sendProtocol; }
    public void setSendProtocol(String sendProtocol) { this.sendProtocol = sendProtocol; }

    public String getSendHost() { return sendHost; }
    public void setSendHost(String sendHost) { this.sendHost = sendHost; }

    public Integer getSendPort() { return sendPort; }
    public void setSendPort(Integer sendPort) { this.sendPort = sendPort; }

    public Map<String, String> getSources() {
        return new LinkedHashMap<String, String>(sources);
    }
}
