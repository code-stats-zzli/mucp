package com.omni.framework.mucp.driver;

import com.omni.framework.mucp.RuntimeConfig;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 驱动描述：JDBC 式的实现类元数据。
 *
 * <p>身份为 {@code className@version}。一个连接器类型（web/database/ssh/mail）
 * 下可挂多个驱动实现类与版本（mysql / oracle / postgresql …），按
 * priority &gt; version 选举。driver 必须声明 {@code connectorType}，
 * 表明它服务于哪个统一连接器；id 只是配置侧的逻辑别名。</p>
 *
 * <p>四类来源：builtin / classpath / download / database。</p>
 */
public class DriverDescriptor {

    private final String id;
    private final String className;
    private final String version;
    private final String driverClass;
    private final String databaseType;
    private final String connectorType;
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
    private final MucpDriver driver;
    private final java.util.Map<String, String> options;

    public DriverDescriptor(RuntimeConfig.DriverConfig config, MucpDriver driver) {
        this.id = config.getId();
        this.driver = driver;
        this.className = config.getClassName() != null && !config.getClassName().trim().isEmpty()
                ? config.getClassName()
                : (driver == null ? null : driver.getClass().getName());
        this.version = config.getVersion() == null ? "1.0.0" : config.getVersion();
        this.driverClass = config.getDriverClass();
        this.databaseType = config.getDatabaseType();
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
        this.options = new java.util.LinkedHashMap<String, String>(config.getOptions());
        // 关联的连接器类型：配置优先，其次取驱动实现类声明
        this.connectorType = config.getConnectorType() != null && !config.getConnectorType().trim().isEmpty()
                ? config.getConnectorType()
                : (driver == null ? null : driver.connectorType());
        if (driver != null) {
            if (this.systemTypes.isEmpty()) {
                this.systemTypes.addAll(driver.systemTypes());
            }
            if (this.protocols.isEmpty()) {
                this.protocols.addAll(driver.protocols());
            }
        }
    }

    public static DriverDescriptor builtin(MucpDriver driver) {
        RuntimeConfig.DriverConfig config = new RuntimeConfig.DriverConfig();
        config.setId(driver.id());
        config.setClassName(driver.getClass().getName());
        config.setSource("builtin");
        config.setVersion(driver.version());
        config.setConnectorType(driver.connectorType());
        config.setSystemTypes(driver.systemTypes());
        config.setProtocols(driver.protocols());
        return new DriverDescriptor(config, driver);
    }

    /**
     * 驱动物理身份：类名 + 版本（小类驱动）。
     * 大类驱动不需要版本概念，靠 {@link #getId()} 或类名匹配，见 {@link #familyKey()}。
     */
    public String key() {
        return className + "@" + version;
    }

    public String getKey() {
        return key();
    }

    /** 大类驱动身份：只有 id/类名，无版本；小类驱动仍用 {@link #key()}。 */
    public String familyKey() {
        return id != null && !id.trim().isEmpty() ? id : className;
    }

    /** 是否为大类驱动（内建四类行为驱动）。 */
    public boolean isFamilyDriver() {
        return builtin && (id != null && (id.endsWith("-driver")));
    }

    /** 选择顺序：priority 高 &gt; 内置兜底最后；同分由版本字符串决定。 */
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

    public String getDriverClass() {
        return driverClass;
    }

    public String getDatabaseType() {
        return databaseType;
    }

    public String getConnectorType() {
        return connectorType;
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

    public MucpDriver getDriver() {
        return driver;
    }

    public java.util.Map<String, String> getOptions() {
        return java.util.Collections.unmodifiableMap(options);
    }

    /** 校验签名覆盖内容：与 manifest 签名思路一致，防止驱动描述被篡改。 */
    public String signedContent() {
        return id + "|" + version + "|" + className + "|" + connectorType + "|" + source + "|" + location
                + "|" + join(systemTypes) + "|" + join(protocols) + "|" + priority;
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
        return Arrays.asList("connect", "authenticate", "close");
    }
}
