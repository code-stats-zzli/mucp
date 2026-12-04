package com.omni.framework.mucp.catalog;

import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 目录加载：把 YAML 的 {@code mucpDrivers / connectors / authStrategies / fingerprints}
 * 解析成 {@link MucpCatalog}。只负责解析，不做合并校验。
 */
public final class CatalogLoader {

    private CatalogLoader() {
    }

    public static MucpCatalog loadClasspath(String resource) {
        InputStream in = CatalogLoader.class.getClassLoader().getResourceAsStream(resource);
        if (in == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "内置目录不存在: " + resource);
        }
        try {
            return load(in);
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
                // 忽略关闭异常
            }
        }
    }

    /** 独立加载：直接生成一份目录（用于初次装载）。 */
    public static MucpCatalog load(InputStream in) {
        MucpCatalog catalog = new MucpCatalog();
        Object root = new org.yaml.snakeyaml.Yaml().load(in);
        if (root instanceof Map) {
            apply(catalog, asMap(root));
        }
        return catalog;
    }

    /**
     * 上层覆盖：把一份 YAML 结构当成 overlay 合进现有目录。
     *
     * <p>必须走 overlay 而不是直接 {@link #apply}，否则上层只写一个型号就会把
     * 整个连接器的其余型号冲掉——这正是旧版最容易踩的坑。</p>
     */
    public static void mergeInto(MucpCatalog base, Map<String, Object> root) {
        MucpCatalog overlay = new MucpCatalog();
        apply(overlay, root);
        base.merge(overlay);
    }

    public static void apply(MucpCatalog catalog, Map<String, Object> root) {
        Object drivers = root.get("mucpDrivers");
        if (drivers instanceof List) {
            for (Object item : (List<?>) drivers) {
                MucpCatalog.Driver driver = driver(asMap(item));
                if (driver.getId() != null) {
                    catalog.addDriver(driver);
                }
            }
        }

        Map<String, Object> connectors = child(root, "connectors");
        for (Map.Entry<String, Object> entry : connectors.entrySet()) {
            catalog.addConnector(connector(entry.getKey(), asMap(entry.getValue())));
        }

        Object strategies = root.get("authStrategies");
        if (strategies instanceof List) {
            for (Object item : (List<?>) strategies) {
                Map<String, Object> values = asMap(item);
                MucpCatalog.AuthStrategy strategy = new MucpCatalog.AuthStrategy();
                strategy.setId(str(values.get("id")));
                strategy.setTemplate(str(values.get("template")));
                strategy.setClassName(str(values.get("class")));
                strategy.setDescription(str(values.get("description")));
                strategy.setOptions(strMap(values.get("options")));
                strategy.setFields(strMap(values.get("fields")));
                strategy.setHeaders(strMap(values.get("headers")));
                strategy.setSource(MucpCatalog.SOURCE_CONFIG);
                if (strategy.getId() != null) {
                    catalog.addAuthStrategy(strategy);
                }
            }
        }

        applyFingerprints(catalog.fingerprints(), child(root, "fingerprints"));
    }

    private static MucpCatalog.Connector connector(String id, Map<String, Object> values) {
        MucpCatalog.Connector connector = new MucpCatalog.Connector();
        connector.setId(id);
        connector.setDefaultSystem(str(values.get("default")));
        connector.setSource(MucpCatalog.SOURCE_CONFIG);
        Map<String, Object> systems = child(values, "systems");
        for (Map.Entry<String, Object> entry : systems.entrySet()) {
            connector.addSystem(system(entry.getKey(), asMap(entry.getValue())));
        }
        return connector;
    }

    private static MucpCatalog.System system(String key, Map<String, Object> values) {
        MucpCatalog.System system = new MucpCatalog.System();
        system.setKey(key);
        system.setProtocol(str(values.get("protocol")));
        system.setPorts(intList(values.get("ports")));
        system.setHost(str(values.get("host")));
        system.setAuth(str(values.get("auth")));
        system.setSubsystem(str(values.get("subsystem")));
        system.setSend(send(asMap(values.get("send"))));
        system.setSource(MucpCatalog.SOURCE_CONFIG);
        Object versions = values.get("versions");
        if (versions instanceof List) {
            for (Object item : (List<?>) versions) {
                Map<String, Object> bandValues = asMap(item);
                MucpCatalog.Band band = new MucpCatalog.Band();
                band.setRange(str(bandValues.get("range")));
                band.setClassName(str(bandValues.get("class")));
                band.setJar(str(bandValues.get("jar")));
                system.getVersions().add(band);
            }
        }
        return system;
    }

    private static MucpCatalog.Send send(Map<String, Object> values) {
        if (values.isEmpty()) {
            return null;
        }
        MucpCatalog.Send send = new MucpCatalog.Send();
        send.setProtocol(str(values.get("protocol")));
        send.setHost(str(values.get("host")));
        send.setPort(integer(values.get("port")));
        return send;
    }

    private static MucpCatalog.Driver driver(Map<String, Object> values) {
        MucpCatalog.Driver driver = new MucpCatalog.Driver();
        driver.setId(str(values.get("id")));
        driver.setConnectorId(str(values.get("connector")));
        driver.setClassName(str(values.get("class")));
        String source = str(values.get("source"));
        driver.setSource(source == null ? MucpCatalog.SOURCE_BUILTIN : source);
        driver.setDefaultDriver(Boolean.TRUE.equals(bool(values.get("default"))));
        driver.setLocation(str(values.get("location")));
        driver.setSha256(str(values.get("sha256")));
        driver.setSignature(str(values.get("signature")));
        driver.setOptions(strMap(values.get("options")));
        driver.setOrigin(MucpCatalog.SOURCE_CONFIG);
        return driver;
    }

    private static void applyFingerprints(Fingerprints fingerprints, Map<String, Object> values) {
        if (values.isEmpty()) {
            return;
        }
        Object ports = values.get("ports");
        if (ports instanceof List) {
            for (Object item : (List<?>) ports) {
                Map<String, Object> ruleValues = asMap(item);
                Fingerprints.PortRule rule = new Fingerprints.PortRule();
                rule.setName(str(ruleValues.get("name")));
                rule.setPort(integer(ruleValues.get("port")));
                rule.setPortMin(integer(ruleValues.get("portMin")));
                rule.setPortMax(integer(ruleValues.get("portMax")));
                rule.setSystem(str(ruleValues.get("system")));
                rule.setConnector(str(ruleValues.get("connector")));
                rule.setProtocol(str(ruleValues.get("protocol")));
                Integer confidence = integer(ruleValues.get("confidence"));
                if (confidence != null) {
                    rule.setConfidence(confidence);
                }
                fingerprints.addPortRule(rule);
            }
        }
        Object services = values.get("services");
        if (services instanceof List) {
            for (Object item : (List<?>) services) {
                Map<String, Object> ruleValues = asMap(item);
                Fingerprints.ServiceRule rule = new Fingerprints.ServiceRule();
                rule.setName(str(ruleValues.get("name")));
                rule.setBanner(str(ruleValues.get("banner")));
                rule.setHeaders(strMap(ruleValues.get("header")));
                rule.setSystem(str(ruleValues.get("system")));
                rule.setConnector(str(ruleValues.get("connector")));
                rule.setProtocol(str(ruleValues.get("protocol")));
                rule.setVersionRegex(str(ruleValues.get("versionRegex")));
                Integer confidence = integer(ruleValues.get("confidence"));
                if (confidence != null) {
                    rule.setConfidence(confidence);
                }
                fingerprints.addServiceRule(rule);
            }
        }
        Object unsupported = values.get("unsupported");
        if (unsupported instanceof List) {
            for (Object item : (List<?>) unsupported) {
                Map<String, Object> ruleValues = asMap(item);
                Integer port = integer(ruleValues.get("port"));
                String hint = str(ruleValues.get("hint"));
                if (port != null && hint != null) {
                    fingerprints.addUnsupported(port, hint);
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> asMap(Object value) {
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        if (value instanceof Map) {
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                result.put(String.valueOf(entry.getKey()), entry.getValue());
            }
        }
        return result;
    }

    static Map<String, Object> child(Map<String, Object> parent, String key) {
        Object value = parent.get(key);
        return asMap(value);
    }

    static String str(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    static Integer integer(Object value) {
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

    static Boolean bool(Object value) {
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        if (value == null) {
            return null;
        }
        return Boolean.valueOf(String.valueOf(value).trim());
    }

    static List<Integer> intList(Object value) {
        List<Integer> result = new ArrayList<Integer>();
        if (value instanceof List) {
            for (Object item : (List<?>) value) {
                Integer number = integer(item);
                if (number != null) {
                    result.add(number);
                }
            }
        }
        return result;
    }

    static Map<String, String> strMap(Object value) {
        Map<String, String> result = new LinkedHashMap<String, String>();
        if (value instanceof Map) {
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                String key = str(entry.getKey());
                String text = str(entry.getValue());
                if (key != null && text != null) {
                    result.put(key, text);
                }
            }
        }
        return result;
    }
}
