package com.omni.framework.mucp.auth;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** AuthFlow 的可选参数：适配器私有配置，不污染 MucpUrl 的公共字段。 */
public final class FlowOptions {

    private final Map<String, String> values;

    public FlowOptions(Map<String, String> values) {
        this.values = values == null
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, String>(values));
    }

    public static FlowOptions empty() {
        return new FlowOptions(null);
    }

    /** 链式构建。 */
    public static Builder builder() { return new Builder(); }

    public String get(String key) { return values.get(key); }
    public String get(String key, String fallback) {
        String v = values.get(key);
        return v == null ? fallback : v;
    }
    public boolean has(String key) { return values.containsKey(key); }
    public Map<String, String> asMap() { return values; }

    public static final class Builder {
        private final Map<String, String> values = new LinkedHashMap<String, String>();
        public Builder put(String key, String value) {
            if (value != null) { values.put(key, value); }
            return this;
        }
        public FlowOptions build() { return new FlowOptions(values); }
    }
}
