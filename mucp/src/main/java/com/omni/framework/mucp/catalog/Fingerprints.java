package com.omni.framework.mucp.catalog;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 识别规则：端口 / 服务特征 → 型号。
 *
 * <p>分工：标准端口的归属由 {@code connectors.*.systems[].ports} 自动生成索引，
 * 这里只补三类——例外端口（含端口段）、非端口证据（横幅 / 响应头）、
 * 认得出但没建模的服务。上层同名规则覆盖下层。</p>
 */
public class Fingerprints {

    private final Map<String, PortRule> ports = new LinkedHashMap<String, PortRule>();
    private final Map<String, ServiceRule> services = new LinkedHashMap<String, ServiceRule>();
    private final Map<Integer, String> unsupported = new LinkedHashMap<Integer, String>();

    public void addPortRule(PortRule rule) {
        if (rule != null && rule.getName() != null) {
            ports.put(rule.getName(), rule);
        }
    }

    public void addServiceRule(ServiceRule rule) {
        if (rule != null && rule.getName() != null) {
            services.put(rule.getName(), rule);
        }
    }

    public void addUnsupported(int port, String hint) {
        unsupported.put(port, hint);
    }

    /** 显式端口规则优先：精确端口 > 端口段，同分取置信度高者。 */
    public PortRule portRule(int port) {
        PortRule best = null;
        for (PortRule rule : ports.values()) {
            if (!rule.matches(port)) {
                continue;
            }
            if (best == null || rule.getConfidence() > best.getConfidence()) {
                best = rule;
            }
        }
        return best;
    }

    /** 服务特征匹配：横幅或响应头任一命中即可，取置信度最高。 */
    public ServiceRule matchService(String banner, Map<String, String> headers) {
        ServiceRule best = null;
        for (ServiceRule rule : services.values()) {
            if (!rule.matches(banner, headers)) {
                continue;
            }
            if (best == null || rule.getConfidence() > best.getConfidence()) {
                best = rule;
            }
        }
        return best;
    }

    public String unsupportedHint(int port) {
        return unsupported.get(port);
    }

    public Collection<PortRule> portRules() {
        return new ArrayList<PortRule>(ports.values());
    }

    public Collection<ServiceRule> serviceRules() {
        return new ArrayList<ServiceRule>(services.values());
    }

    public Map<Integer, String> unsupported() {
        return new LinkedHashMap<Integer, String>(unsupported);
    }

    public void merge(Fingerprints overlay) {
        if (overlay == null) {
            return;
        }
        for (PortRule rule : overlay.ports.values()) {
            PortRule existing = ports.get(rule.getName());
            if (existing == null) {
                ports.put(rule.getName(), rule);
            } else {
                existing.overrideWith(rule);
            }
        }
        for (ServiceRule rule : overlay.services.values()) {
            ServiceRule existing = services.get(rule.getName());
            if (existing == null) {
                services.put(rule.getName(), rule);
            } else {
                existing.overrideWith(rule);
            }
        }
        unsupported.putAll(overlay.unsupported);
    }

    /** 端口规则。 */
    public static class PortRule {
        private String name;
        private Integer port;
        private Integer portMin;
        private Integer portMax;
        private String system;
        private String connector;
        private String protocol;
        private int confidence = 70;

        public boolean matches(int candidate) {
            if (port != null) {
                return port == candidate;
            }
            if (portMin != null && portMax != null) {
                return candidate >= portMin && candidate <= portMax;
            }
            return false;
        }

        void overrideWith(PortRule other) {
            if (other.port != null) {
                port = other.port;
                portMin = other.portMin;
                portMax = other.portMax;
            } else if (other.portMin != null && other.portMax != null) {
                port = null;
                portMin = other.portMin;
                portMax = other.portMax;
            }
            if (other.system != null) {
                system = other.system;
            }
            if (other.connector != null) {
                connector = other.connector;
            }
            if (other.protocol != null) {
                protocol = other.protocol;
            }
            confidence = other.confidence;
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public Integer getPort() { return port; }
        public void setPort(Integer port) { this.port = port; }
        public Integer getPortMin() { return portMin; }
        public void setPortMin(Integer portMin) { this.portMin = portMin; }
        public Integer getPortMax() { return portMax; }
        public void setPortMax(Integer portMax) { this.portMax = portMax; }
        public String getSystem() { return system; }
        public void setSystem(String system) { this.system = system; }
        public String getConnector() { return connector; }
        public void setConnector(String connector) { this.connector = connector; }
        public String getProtocol() { return protocol; }
        public void setProtocol(String protocol) { this.protocol = protocol; }
        public int getConfidence() { return confidence; }
        public void setConfidence(int confidence) { this.confidence = confidence; }
    }

    /** 服务特征规则：横幅正则 + 响应头正则，可选版本抽取。 */
    public static class ServiceRule {
        private String name;
        private String banner;
        private Map<String, String> headers = new LinkedHashMap<String, String>();
        private String system;
        private String connector;
        private String protocol;
        private String versionRegex;
        private int confidence = 80;

        public boolean matches(String bannerText, Map<String, String> responseHeaders) {
            if (banner != null && bannerText != null && compile(banner).matcher(bannerText).find()) {
                return true;
            }
            if (!headers.isEmpty() && responseHeaders != null) {
                for (Map.Entry<String, String> entry : headers.entrySet()) {
                    String actual = responseHeaders.get(entry.getKey());
                    if (actual != null && compile(entry.getValue()).matcher(actual).find()) {
                        return true;
                    }
                }
            }
            return false;
        }

        private static Pattern compile(String regex) {
            try {
                return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);
            } catch (PatternSyntaxException e) {
                return Pattern.compile("a^");
            }
        }

        void overrideWith(ServiceRule other) {
            if (other.banner != null) {
                banner = other.banner;
                headers = other.headers;
            }
            if (other.system != null) {
                system = other.system;
            }
            if (other.connector != null) {
                connector = other.connector;
            }
            if (other.protocol != null) {
                protocol = other.protocol;
            }
            if (other.versionRegex != null) {
                versionRegex = other.versionRegex;
            }
            confidence = other.confidence;
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getBanner() { return banner; }
        public void setBanner(String banner) { this.banner = banner; }
        public Map<String, String> getHeaders() { return headers; }
        public void setHeaders(Map<String, String> headers) {
            this.headers = headers == null ? new LinkedHashMap<String, String>() : headers;
        }
        public String getSystem() { return system; }
        public void setSystem(String system) { this.system = system; }
        public String getConnector() { return connector; }
        public void setConnector(String connector) { this.connector = connector; }
        public String getProtocol() { return protocol; }
        public void setProtocol(String protocol) { this.protocol = protocol; }
        public String getVersionRegex() { return versionRegex; }
        public void setVersionRegex(String versionRegex) { this.versionRegex = versionRegex; }
        public int getConfidence() { return confidence; }
        public void setConfidence(int confidence) { this.confidence = confidence; }
    }
}
