package com.omni.framework.mucp.driver;

import com.omni.framework.mucp.catalog.MucpCatalog;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 驱动描述：注册表与诊断接口看到的视图。
 *
 * <p>身份就是 id（无版本）；className 用于唯一性校验与显式指定驱动时的匹配。</p>
 */
public class DriverDescriptor {

    private final String id;
    private final String className;
    private final String connectorId;
    private final String source;
    private final boolean defaultDriver;
    private final String location;
    private final String sha256;
    private final String signature;
    private final Map<String, String> options;
    private final MucpDriver driver;

    public DriverDescriptor(MucpCatalog.Driver spec, MucpDriver driver) {
        this.id = spec.getId();
        this.driver = driver;
        this.className = spec.getClassName() != null && !spec.getClassName().trim().isEmpty()
                ? spec.getClassName()
                : (driver == null ? null : driver.getClass().getName());
        this.connectorId = spec.getConnectorId() != null && !spec.getConnectorId().trim().isEmpty()
                ? spec.getConnectorId()
                : (driver == null ? null : driver.connectorType());
        this.source = spec.getSource() == null ? MucpCatalog.SOURCE_BUILTIN : spec.getSource();
        this.defaultDriver = spec.isDefaultDriver();
        this.location = spec.getLocation();
        this.sha256 = spec.getSha256();
        this.signature = spec.getSignature();
        this.options = spec.getOptions() == null
                ? new LinkedHashMap<String, String>() : new LinkedHashMap<String, String>(spec.getOptions());
    }

    /** 驱动身份即 id。 */
    public String key() {
        return id;
    }

    /** 下载来源的签名内容：只覆盖决定加载行为的字段。 */
    public String signedContent() {
        return id + "|" + className + "|" + connectorId + "|" + source + "|" + location;
    }

    public String getId() { return id; }
    public String getClassName() { return className; }
    public String getConnectorId() { return connectorId; }
    public String getSource() { return source; }
    public boolean isDefaultDriver() { return defaultDriver; }
    public String getLocation() { return location; }
    public String getSha256() { return sha256; }
    public String getSignature() { return signature; }
    public Map<String, String> getOptions() { return options; }
    public MucpDriver getDriver() { return driver; }
}
