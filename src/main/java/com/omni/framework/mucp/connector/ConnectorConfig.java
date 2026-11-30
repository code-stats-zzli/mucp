package com.omni.framework.mucp.connector;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 连接器连接配置：不含明文密码，凭证由 AuthBroker 注入。 */
public class ConnectorConfig {

    private boolean mock = true;
    private int timeoutMs = 5000;
    private Map<String, String> options = new LinkedHashMap<String, String>();

    public ConnectorConfig() {
    }

    public ConnectorConfig(boolean mock, int timeoutMs, Map<String, String> options) {
        this.mock = mock;
        this.timeoutMs = timeoutMs;
        if (options != null) {
            this.options.putAll(options);
        }
    }

    public String option(String key) {
        return options.get(key);
    }

    public String option(String key, String defaultValue) {
        String value = options.get(key);
        return value == null || value.isEmpty() ? defaultValue : value;
    }

    public boolean isMock() {
        return mock;
    }

    public void setMock(boolean mock) {
        this.mock = mock;
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(int timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    public Map<String, String> getOptions() {
        return Collections.unmodifiableMap(options);
    }

    public void setOptions(Map<String, String> options) {
        this.options = options == null ? new LinkedHashMap<String, String>() : options;
    }
}
