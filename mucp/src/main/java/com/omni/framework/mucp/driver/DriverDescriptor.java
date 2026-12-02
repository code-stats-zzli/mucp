package com.omni.framework.mucp.driver;

import com.omni.framework.mucp.RuntimeConfig;
import com.omni.framework.mucp.connector.MucpConnector;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 运行时驱动描述：统一表达"一切皆是驱动"。
 *
 * <p>驱动身份为 {@code className@version}，而不是单个 id：同一个连接类型
 * （web / database / ssh / mail / queue 等）下可以同时注册多个类、多个版本，
 * 由 priority 与 version 决定谁是最优。id 只作为配置侧的逻辑别名保留。</p>
 *
 * <p>来源 source：builtin（ServiceLoader 内置兜底）/ classpath（反射加载指定类名）/
 * download（校验后从 URL 下载 jar 加载）/ database（从数据库读取驱动行再反射加载）。</p>
 */
public class DriverDescriptor {

    private final String id;
    private final String className;
    private final String version;
    private final String source;
    private final String location;
    private final String sha256;
    private final String signature;
    private final String query;
    private final String authStrategy;
    private final List<String> systemTypes;
    private final List<String> protocols;
    private final int priority;
    private final boolean builtin;
    private final MucpConnector connector;

    public DriverDescriptor(RuntimeConfig.DriverConfig config, MucpConnector connector) {
        this.id = config.getId();
        // className 是驱动的物理身份：未显式配置时由连接器实现类推断，
        // 保证 builtin / classpath / download / database 四种来源都有稳定身份。
        this.className = config.getClassName() != null && !config.getClassName().trim().isEmpty()
                ? config.getClassName()
                : (connector == null ? null : connector.getClass().getName());
        this.version = config.getVersion() == null ? "1.0.0" : config.getVersion();
        this.source = config.getSource() == null ? "builtin" : config.getSource();
        this.location = config.getLocation();
        this.sha256 = config.getSha256();
        this.signature = config.getSignature();
        this.query = config.getQuery();
        this.authStrategy = config.getAuthStrategy();
        this.systemTypes = new ArrayList<String>(config.getSystemTypes());
        this.protocols = new ArrayList<String>(config.getProtocols());
        this.priority = config.getPriority();
        this.builtin = "builtin".equalsIgnoreCase(source);
        this.connector = connector;
        if (connector != null) {
            if (this.systemTypes.isEmpty()) {
                this.systemTypes.addAll(connector.systemTypes());
            }
            if (this.protocols.isEmpty()) {
                this.protocols.addAll(connector.protocols());
            }
        }
    }

    public static DriverDescriptor builtin(MucpConnector connector) {
        RuntimeConfig.DriverConfig config = new RuntimeConfig.DriverConfig();
        config.setId(connector.id());
        config.setClassName(connector.getClass().getName());
        config.setSource("builtin");
        if (connector.manifest() != null) {
            config.setVersion(connector.manifest().getVersion());
            config.setSystemTypes(connector.systemTypes());
            config.setProtocols(connector.protocols());
        }
        return new DriverDescriptor(config, connector);
    }

    /** 驱动唯一身份：类名 + 版本。同一类型可挂多个这样的身份。 */
    public String key() {
        return className + "@" + version;
    }

    /** 选择顺序：显式配置 &gt; priority 高 &gt; 版本字符串比较 &gt; 内置兜底最后。 */
    public int selectionScore() {
        int score = priority * 1000;
        if (builtin) {
            score -= 100000;
        }
        return score;
    }

    public String getId() {
        return id;
    }

    public String getClassName() {
        return className;
    }

    public String getVersion() {
        return version;
    }

    public String getSource() {
        return source;
    }

    public String getLocation() {
        return location;
    }

    public String getSha256() {
        return sha256;
    }

    public String getSignature() {
        return signature;
    }

    public String getQuery() {
        return query;
    }

    public String getAuthStrategy() {
        return authStrategy;
    }

    public List<String> getSystemTypes() {
        return systemTypes;
    }

    public List<String> getProtocols() {
        return protocols;
    }

    public int getPriority() {
        return priority;
    }

    public boolean isBuiltin() {
        return builtin;
    }

    public MucpConnector getConnector() {
        return connector;
    }

    /** 校验签名覆盖内容：与 manifest 签名思路一致，防止驱动描述被篡改。 */
    public String signedContent() {
        return id + "|" + version + "|" + className + "|" + source + "|" + location + "|" + join(systemTypes)
                + "|" + join(protocols) + "|" + priority;
    }

    private static String join(List<String> values) {
        StringBuilder sb = new StringBuilder();
        for (String value : values) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(value);
        }
        return sb.toString();
    }

    public List<String> capabilities() {
        return Arrays.asList("probe", "connect", "authenticate", "invoke", "close");
    }
}
