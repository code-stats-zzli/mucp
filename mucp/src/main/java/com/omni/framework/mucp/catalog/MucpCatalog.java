package com.omni.framework.mucp.catalog;

import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 内置目录：连接器 → 子系统型号 → 版本段 → 驱动类名。
 *
 * <p>三个要点：
 * <ul>
 *   <li>连接器是"连什么"的容器；驱动是"谁开连接"，通过 {@code connector} 字段
 *       在定义时绑死，未绑定或绑定到不存在的连接器一律启动失败；</li>
 *   <li>驱动没有版本概念，id 与类名都唯一；只有型号的版本段才映射驱动类名；</li>
 *   <li>合并按 id / key 逐项覆盖，未写字段继承下层，数组按 id 合并而不是整体替换。</li>
 * </ul>
 */
public class MucpCatalog {

    public static final String SOURCE_BUILTIN = "builtin";
    public static final String SOURCE_CONFIG = "config";

    private final Map<String, Connector> connectors = new LinkedHashMap<String, Connector>();
    private final Map<String, Driver> drivers = new LinkedHashMap<String, Driver>();
    private final Map<String, AuthStrategy> authStrategies = new LinkedHashMap<String, AuthStrategy>();
    /** 连接器域默认授权策略 id：解析链第二段，代码侧 {@code ConnectorModule#auth()} 声明。 */
    private final Map<String, String> defaultAuth = new LinkedHashMap<String, String>();
    private final Fingerprints fingerprints = new Fingerprints();

    public Collection<Connector> connectors() {
        return new ArrayList<Connector>(connectors.values());
    }

    public Connector connector(String id) {
        return id == null ? null : connectors.get(id);
    }

    public System system(String connectorId, String key) {
        Connector connector = connector(connectorId);
        return connector == null || key == null ? null : connector.systems.get(key);
    }

    /** 型号只属于一个连接器时返回该连接器；多义返回 null。 */
    public String connectorOfSystem(String systemKey) {
        if (systemKey == null) {
            return null;
        }
        String found = null;
        for (Connector connector : connectors.values()) {
            if (connector.systems.containsKey(systemKey)) {
                if (found != null) {
                    return null;
                }
                found = connector.id;
            }
        }
        return found;
    }

    public String defaultSystem(String connectorId) {
        Connector connector = connector(connectorId);
        return connector == null ? null : connector.defaultSystem;
    }

    public Collection<Driver> drivers() {
        return new ArrayList<Driver>(drivers.values());
    }

    public Driver driver(String id) {
        return id == null ? null : drivers.get(id);
    }

    public Driver driverByClass(String className) {
        if (className == null) {
            return null;
        }
        for (Driver driver : drivers.values()) {
            if (className.equals(driver.className)) {
                return driver;
            }
        }
        return null;
    }

    public Collection<Driver> driversOf(String connectorId) {
        List<Driver> result = new ArrayList<Driver>();
        for (Driver driver : drivers.values()) {
            if (driver.connectorId != null && driver.connectorId.equals(connectorId)) {
                result.add(driver);
            }
        }
        return result;
    }

    public Driver defaultDriver(String connectorId) {
        for (Driver driver : drivers.values()) {
            if (driver.defaultDriver && driver.connectorId != null && driver.connectorId.equals(connectorId)) {
                return driver;
            }
        }
        return null;
    }

    public Collection<AuthStrategy> authStrategies() {
        return new ArrayList<AuthStrategy>(authStrategies.values());
    }

    public AuthStrategy authStrategy(String id) {
        return id == null ? null : authStrategies.get(id);
    }

    /** 连接器的域默认授权策略 id；未声明时返回 {@code null}，由解析链落到无认证。 */
    public String defaultAuth(String connectorId) {
        return connectorId == null ? null : defaultAuth.get(connectorId);
    }

    public void setDefaultAuth(String connectorId, String authId) {
        if (connectorId != null && authId != null && !authId.trim().isEmpty()) {
            defaultAuth.put(connectorId, authId.trim());
        }
    }

    public Fingerprints fingerprints() {
        return fingerprints;
    }

    public void addConnector(Connector connector) {
        if (connector != null && connector.id != null) {
            connectors.put(connector.id, connector);
        }
    }

    public void addDriver(Driver driver) {
        if (driver != null && driver.id != null) {
            drivers.put(driver.id, driver);
        }
    }

    public void addAuthStrategy(AuthStrategy strategy) {
        if (strategy != null && strategy.id != null) {
            authStrategies.put(strategy.id, strategy);
        }
    }

    /** 上层覆盖：连接器按 id、型号按 key、驱动按 id、规则按 name。 */
    public void merge(MucpCatalog overlay) {
        if (overlay == null) {
            return;
        }
        for (Connector incoming : overlay.connectors.values()) {
            Connector base = connectors.get(incoming.id);
            if (base == null) {
                connectors.put(incoming.id, incoming.copy());
                continue;
            }
            if (incoming.defaultSystem != null) {
                base.defaultSystem = incoming.defaultSystem;
            }
            if (incoming.source != null) {
                base.source = incoming.source;
            }
            for (System system : incoming.systems.values()) {
                System existing = base.systems.get(system.key);
                if (existing == null) {
                    base.systems.put(system.key, system.copy());
                } else {
                    existing.overrideWith(system);
                }
            }
        }
        for (Driver incoming : overlay.drivers.values()) {
            Driver base = drivers.get(incoming.id);
            if (base == null) {
                drivers.put(incoming.id, incoming.copy());
            } else {
                base.overrideWith(incoming);
            }
        }
        for (AuthStrategy incoming : overlay.authStrategies.values()) {
            AuthStrategy base = authStrategies.get(incoming.id);
            if (base == null) {
                authStrategies.put(incoming.id, incoming.copy());
            } else {
                base.overrideWith(incoming);
            }
        }
        defaultAuth.putAll(overlay.defaultAuth);
        fingerprints.merge(overlay.fingerprints);
    }

    /** 端口归属索引：同一端口被多个型号占用时不进索引（避免随机命中）。 */
    public Map<Integer, PortBinding> portIndex() {
        Map<Integer, PortBinding> index = new LinkedHashMap<Integer, PortBinding>();
        Set<Integer> ambiguous = new LinkedHashSet<Integer>();
        for (Connector connector : connectors.values()) {
            for (System system : connector.systems.values()) {
                for (Integer port : system.ports) {
                    if (port == null) {
                        continue;
                    }
                    if (index.containsKey(port)) {
                        ambiguous.add(port);
                    } else {
                        index.put(port, new PortBinding(connector.id, system.key, system.protocol));
                    }
                }
            }
        }
        for (Integer port : ambiguous) {
            index.remove(port);
        }
        return index;
    }

    /** 端口冲突清单，供启动日志提示；冲突端口只能显式指定型号。 */
    public List<String> ambiguousPorts() {
        Map<Integer, List<String>> owner = new LinkedHashMap<Integer, List<String>>();
        for (Connector connector : connectors.values()) {
            for (System system : connector.systems.values()) {
                for (Integer port : system.ports) {
                    if (port == null) {
                        continue;
                    }
                    List<String> list = owner.get(port);
                    if (list == null) {
                        list = new ArrayList<String>();
                        owner.put(port, list);
                    }
                    list.add(connector.id + "/" + system.key);
                }
            }
        }
        List<String> result = new ArrayList<String>();
        for (Map.Entry<Integer, List<String>> entry : owner.entrySet()) {
            if (entry.getValue().size() > 1) {
                result.add(entry.getKey() + " → " + entry.getValue());
            }
        }
        return result;
    }

    /** 启动校验：驱动绑定、唯一性、默认驱动、版本段完整性。 */
    public void validate() {
        if (connectors.isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, "目录中没有连接器");
        }
        for (Connector connector : connectors.values()) {
            if (connector.id == null || connector.id.trim().isEmpty()) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, "连接器 id 不能为空");
            }
            if (connector.defaultSystem != null && !connector.systems.containsKey(connector.defaultSystem)) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "连接器 " + connector.id + " 的默认型号不存在: " + connector.defaultSystem);
            }
            if (connector.systems.isEmpty()) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "连接器 " + connector.id + " 没有配置任何型号");
            }
            for (System system : connector.systems.values()) {
                if (system.protocol == null || system.protocol.trim().isEmpty()) {
                    throw new MucpException(MucpErrorCode.MUCP_PROTOCOL_UNKNOWN,
                            "型号 " + connector.id + "/" + system.key + " 未指定 protocol");
                }
                for (Band band : system.versions) {
                    if (band.className == null || band.className.trim().isEmpty()) {
                        throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                                "型号 " + connector.id + "/" + system.key
                                        + " 的版本段 " + band.range + " 未指定 class");
                    }
                }
            }
        }

        Map<String, String> classOwner = new LinkedHashMap<String, String>();
        for (Driver driver : drivers.values()) {
            if (driver.id == null || driver.id.trim().isEmpty()) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, "驱动 id 不能为空");
            }
            if (driver.className == null || driver.className.trim().isEmpty()) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "驱动 " + driver.id + " 未指定 class");
            }
            if (driver.connectorId == null || driver.connectorId.trim().isEmpty()) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "驱动 " + driver.id + " 未绑定连接器（connector 必须显式声明）");
            }
            if (!connectors.containsKey(driver.connectorId)) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "驱动 " + driver.id + " 声明的连接器 " + driver.connectorId + " 不存在");
            }
            String previous = classOwner.put(driver.className, driver.id);
            if (previous != null) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "驱动类名重复: " + driver.className + "（" + previous + " 与 " + driver.id + "）");
            }
        }

        for (AuthStrategy strategy : authStrategies.values()) {
            if (strategy.id == null || strategy.id.trim().isEmpty()) {
                throw new MucpException(MucpErrorCode.MUCP_AUTH_REQUIRED, "授权策略 id 不能为空");
            }
        }
    }

    /** 连接器定义。 */
    public static class Connector {
        private String id;
        private String defaultSystem;
        private String source = SOURCE_CONFIG;
        private final Map<String, System> systems = new LinkedHashMap<String, System>();

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getDefaultSystem() { return defaultSystem; }
        public void setDefaultSystem(String defaultSystem) { this.defaultSystem = defaultSystem; }
        public String getSource() { return source; }
        public void setSource(String source) { this.source = source; }
        public Map<String, System> getSystems() { return systems; }

        public void addSystem(System system) {
            if (system != null && system.key != null) {
                system.connectorId = id;
                systems.put(system.key, system);
            }
        }

        Connector copy() {
            Connector copy = new Connector();
            copy.id = id;
            copy.defaultSystem = defaultSystem;
            copy.source = source;
            for (System system : systems.values()) {
                copy.systems.put(system.key, system.copy());
            }
            return copy;
        }
    }

    /** 子系统型号。 */
    public static class System {
        private String key;
        private String connectorId;
        private String protocol;
        private List<Integer> ports = new ArrayList<Integer>();
        private String host;
        private String auth;
        private String subsystem;
        private Send send;
        private List<Band> versions = new ArrayList<Band>();
        private String source = SOURCE_CONFIG;

        /** 版本段匹配：命中返回该段，都不命中回落第一段（版本是提示，不是选择障碍）。 */
        public Band band(String version) {
            if (versions.isEmpty()) {
                return null;
            }
            for (Band band : versions) {
                if (band.matches(version)) {
                    return band;
                }
            }
            return versions.get(0);
        }

        void overrideWith(System other) {
            if (other.protocol != null) {
                protocol = other.protocol;
            }
            if (!other.ports.isEmpty()) {
                ports = new ArrayList<Integer>(other.ports);
            }
            if (other.host != null) {
                host = other.host;
            }
            if (other.auth != null) {
                auth = other.auth;
            }
            if (other.subsystem != null) {
                subsystem = other.subsystem;
            }
            if (other.send != null) {
                send = other.send;
            }
            if (!other.versions.isEmpty()) {
                for (Band band : other.versions) {
                    Band existing = findBand(band.range);
                    if (existing == null) {
                        versions.add(band);
                    } else {
                        existing.overrideWith(band);
                    }
                }
            }
            if (other.source != null) {
                source = other.source;
            }
        }

        private Band findBand(String range) {
            for (Band band : versions) {
                if (band.range != null && band.range.equals(range)) {
                    return band;
                }
            }
            return null;
        }

        System copy() {
            System copy = new System();
            copy.key = key;
            copy.connectorId = connectorId;
            copy.protocol = protocol;
            copy.ports = new ArrayList<Integer>(ports);
            copy.host = host;
            copy.auth = auth;
            copy.subsystem = subsystem;
            copy.send = send == null ? null : send.copy();
            for (Band band : versions) {
                copy.versions.add(band.copy());
            }
            copy.source = source;
            return copy;
        }

        public String getKey() { return key; }
        public void setKey(String key) { this.key = key; }
        public String getConnectorId() { return connectorId; }
        public void setConnectorId(String connectorId) { this.connectorId = connectorId; }
        public String getProtocol() { return protocol; }
        public void setProtocol(String protocol) { this.protocol = protocol; }
        public List<Integer> getPorts() { return ports; }
        public void setPorts(List<Integer> ports) {
            this.ports = ports == null ? new ArrayList<Integer>() : ports;
        }
        public String getHost() { return host; }
        public void setHost(String host) { this.host = host; }
        public String getAuth() { return auth; }
        public void setAuth(String auth) { this.auth = auth; }
        public String getSubsystem() { return subsystem; }
        public void setSubsystem(String subsystem) { this.subsystem = subsystem; }
        public Send getSend() { return send; }
        public void setSend(Send send) { this.send = send; }
        public List<Band> getVersions() { return versions; }
        public void setVersions(List<Band> versions) {
            this.versions = versions == null ? new ArrayList<Band>() : versions;
        }
        public String getSource() { return source; }
        public void setSource(String source) { this.source = source; }
    }

    /** 版本段：范围 → 底层驱动类名。 */
    public static class Band {
        private String range = "*";
        private String className;
        private String jar;
        private VersionRange compiled = VersionRange.any();

        public boolean matches(String version) {
            return compiled.matches(version);
        }

        void overrideWith(Band other) {
            if (other.className != null) {
                className = other.className;
            }
            if (other.jar != null) {
                jar = other.jar;
            }
        }

        Band copy() {
            Band copy = new Band();
            copy.range = range;
            copy.className = className;
            copy.jar = jar;
            copy.compiled = compiled;
            return copy;
        }

        public String getRange() { return range; }
        public void setRange(String range) {
            this.range = range == null || range.trim().isEmpty() ? "*" : range.trim();
            this.compiled = VersionRange.parse(this.range);
        }
        public String getClassName() { return className; }
        public void setClassName(String className) { this.className = className; }
        public String getJar() { return jar; }
        public void setJar(String jar) { this.jar = jar; }
    }

    /** 邮件发信端点。 */
    public static class Send {
        private String protocol;
        private String host;
        private Integer port;

        Send copy() {
            Send copy = new Send();
            copy.protocol = protocol;
            copy.host = host;
            copy.port = port;
            return copy;
        }

        public String getProtocol() { return protocol; }
        public void setProtocol(String protocol) { this.protocol = protocol; }
        public String getHost() { return host; }
        public void setHost(String host) { this.host = host; }
        public Integer getPort() { return port; }
        public void setPort(Integer port) { this.port = port; }
    }

    /** MUCP 驱动：id 与类名唯一，connector 定义时绑定。 */
    public static class Driver {
        private String id;
        private String connectorId;
        private String className;
        private String source = SOURCE_BUILTIN;
        private boolean defaultDriver;
        private String location;
        private String sha256;
        private String signature;
        private Map<String, String> options = new LinkedHashMap<String, String>();
        private String origin = SOURCE_BUILTIN;

        void overrideWith(Driver other) {
            if (other.className != null) {
                className = other.className;
            }
            if (other.connectorId != null) {
                connectorId = other.connectorId;
            }
            if (other.source != null) {
                source = other.source;
            }
            if (other.location != null) {
                location = other.location;
            }
            if (other.sha256 != null) {
                sha256 = other.sha256;
            }
            if (other.signature != null) {
                signature = other.signature;
            }
            if (!other.options.isEmpty()) {
                options.putAll(other.options);
            }
            defaultDriver = other.defaultDriver;
            origin = other.origin;
        }

        Driver copy() {
            Driver copy = new Driver();
            copy.id = id;
            copy.connectorId = connectorId;
            copy.className = className;
            copy.source = source;
            copy.defaultDriver = defaultDriver;
            copy.location = location;
            copy.sha256 = sha256;
            copy.signature = signature;
            copy.options = new LinkedHashMap<String, String>(options);
            copy.origin = origin;
            return copy;
        }

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getConnectorId() { return connectorId; }
        public void setConnectorId(String connectorId) { this.connectorId = connectorId; }
        public String getClassName() { return className; }
        public void setClassName(String className) { this.className = className; }
        public String getSource() { return source; }
        public void setSource(String source) { this.source = source; }
        public boolean isDefaultDriver() { return defaultDriver; }
        public void setDefaultDriver(boolean defaultDriver) { this.defaultDriver = defaultDriver; }
        public String getLocation() { return location; }
        public void setLocation(String location) { this.location = location; }
        public String getSha256() { return sha256; }
        public void setSha256(String sha256) { this.sha256 = sha256; }
        public String getSignature() { return signature; }
        public void setSignature(String signature) { this.signature = signature; }
        public Map<String, String> getOptions() { return options; }
        public void setOptions(Map<String, String> options) {
            this.options = options == null ? new LinkedHashMap<String, String>() : options;
        }
        public String getOrigin() { return origin; }
        public void setOrigin(String origin) { this.origin = origin; }
    }

    /** 授权策略声明：{@code template} 参数化内置、{@code class} 反射自定义，二选一。 */
    public static class AuthStrategy {
        private String id;
        private String template;
        private String className;
        private String description;
        private Map<String, String> options = new LinkedHashMap<String, String>();
        private Map<String, String> fields = new LinkedHashMap<String, String>();
        private Map<String, String> headers = new LinkedHashMap<String, String>();
        private String source = SOURCE_CONFIG;

        void overrideWith(AuthStrategy other) {
            if (other.template != null) {
                template = other.template;
            }
            if (other.className != null) {
                className = other.className;
            }
            if (other.description != null) {
                description = other.description;
            }
            if (!other.options.isEmpty()) {
                options = new LinkedHashMap<String, String>(other.options);
            }
            if (!other.fields.isEmpty()) {
                fields = new LinkedHashMap<String, String>(other.fields);
            }
            if (!other.headers.isEmpty()) {
                headers = new LinkedHashMap<String, String>(other.headers);
            }
            if (other.source != null) {
                source = other.source;
            }
        }

        AuthStrategy copy() {
            AuthStrategy copy = new AuthStrategy();
            copy.id = id;
            copy.template = template;
            copy.className = className;
            copy.description = description;
            copy.options = new LinkedHashMap<String, String>(options);
            copy.fields = new LinkedHashMap<String, String>(fields);
            copy.headers = new LinkedHashMap<String, String>(headers);
            copy.source = source;
            return copy;
        }

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getTemplate() { return template; }
        public void setTemplate(String template) { this.template = template; }
        public String getClassName() { return className; }
        public void setClassName(String className) { this.className = className; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public Map<String, String> getOptions() { return options; }
        public void setOptions(Map<String, String> options) {
            this.options = options == null ? new LinkedHashMap<String, String>() : options;
        }
        public Map<String, String> getFields() { return fields; }
        public void setFields(Map<String, String> fields) {
            this.fields = fields == null ? new LinkedHashMap<String, String>() : fields;
        }
        public Map<String, String> getHeaders() { return headers; }
        public void setHeaders(Map<String, String> headers) {
            this.headers = headers == null ? new LinkedHashMap<String, String>() : headers;
        }
        public String getSource() { return source; }
        public void setSource(String source) { this.source = source; }
    }

    /** 端口归属。 */
    public static class PortBinding {
        private final String connectorId;
        private final String systemKey;
        private final String protocol;

        public PortBinding(String connectorId, String systemKey, String protocol) {
            this.connectorId = connectorId;
            this.systemKey = systemKey;
            this.protocol = protocol;
        }

        public String getConnectorId() { return connectorId; }
        public String getSystemKey() { return systemKey; }
        public String getProtocol() { return protocol; }
    }
}
