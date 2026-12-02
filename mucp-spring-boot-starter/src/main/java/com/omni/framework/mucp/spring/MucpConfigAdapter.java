package com.omni.framework.mucp.spring;

import com.omni.framework.mucp.RuntimeConfig;
import com.omni.framework.mucp.probe.FingerprintRule;
import com.omni.framework.mucp.util.YamlConfigLoader;

/**
 * 把 Spring 的 mucp.* 属性转换成核心 RuntimeConfig。
 *
 * <p>实现"分层覆盖"的关键：先加载基础配置（内置默认 yml），再用 Spring 属性按 key 覆盖。
 * 包装类型为 null 时表示"未显式配置"，保留下层值；集合按 name/id/endpoint key 覆盖。</p>
 */
public final class MucpConfigAdapter {

    private MucpConfigAdapter() {
    }

    public static RuntimeConfig toRuntimeConfig(MucpProperties properties) {
        RuntimeConfig config = loadBase(properties.getBaseConfig());

        MucpProperties.Runtime runtime = properties.getRuntime();
        if (runtime.getMock() != null) {
            config.setMock(runtime.getMock());
        }
        if (runtime.getRequestTimeoutMs() != null) {
            config.setRequestTimeoutMs(runtime.getRequestTimeoutMs());
        }
        if (runtime.getSessionTtlMinutes() != null) {
            config.setSessionTtlMinutes(runtime.getSessionTtlMinutes());
        }
        if (runtime.getMcpServer() != null) {
            config.setMcpServer(runtime.getMcpServer());
        }
        if (properties.getRegistry().getSigningSecret() != null) {
            config.setSigningSecret(properties.getRegistry().getSigningSecret());
        }

        for (MucpProperties.Fingerprint item : properties.getFingerprints()) {
            FingerprintRule rule = new FingerprintRule();
            rule.setName(item.getName());
            rule.setPort(item.getPort());
            rule.setPortMin(item.getPortMin());
            rule.setPortMax(item.getPortMax());
            rule.setSystemType(item.getSystemType());
            rule.setProtocol(item.getProtocol());
            rule.setBannerContains(item.getBannerContains());
            if (item.getConfidence() != null) {
                rule.setConfidence(item.getConfidence());
            }
            if (item.getPriority() != null) {
                rule.setPriority(item.getPriority());
            }
            config.fingerprintsForWrite().put(rule.key(), rule);
        }

        for (MucpProperties.Driver item : properties.getDrivers()) {
            RuntimeConfig.DriverConfig driver = toDriverConfig(item);
            if (driver != null) {
                config.driversForWrite().put(driver.getId(), driver);
            }
        }

        // 公共驱动配置：按 id 定义一次，端点引用
        for (MucpProperties.Driver item : properties.getDriverConfigs()) {
            RuntimeConfig.DriverConfig driver = toDriverConfig(item);
            if (driver != null) {
                config.driverConfigsForWrite().put(driver.getId(), driver);
            }
        }

        // 大类驱动：id/class 匹配、无版本、内建兜底
        for (MucpProperties.FamilyDriver item : properties.getFamilyDrivers()) {
            if (item.getId() == null) {
                continue;
            }
            RuntimeConfig.FamilyDriverConfig family = new RuntimeConfig.FamilyDriverConfig();
            family.setId(item.getId());
            family.setClassName(item.getClassName());
            family.setConnectorType(item.getConnectorType());
            family.setAuthStrategy(item.getAuthStrategy());
            if (item.getPriority() != null) {
                family.setPriority(item.getPriority());
            }
            if (item.getEnabled() != null) {
                family.setEnabled(item.getEnabled());
            }
            config.familyDriversForWrite().put(family.getId(), family);
        }

        for (MucpProperties.AuthStrategy item : properties.getAuthStrategies()) {
            if (item.getId() == null) {
                continue;
            }
            RuntimeConfig.AuthStrategyConfig strategy = new RuntimeConfig.AuthStrategyConfig();
            strategy.setId(item.getId());
            strategy.setClassName(item.getClassName());
            strategy.setDescription(item.getDescription());
            config.authStrategiesForWrite().put(strategy.getId(), strategy);
        }

        for (java.util.Map.Entry<String, MucpProperties.Endpoint> entry : properties.getEndpoints().entrySet()) {
            MucpProperties.Endpoint item = entry.getValue();
            if (item == null) {
                continue;
            }
            RuntimeConfig.EndpointConfig endpoint = new RuntimeConfig.EndpointConfig();
            endpoint.setEndpoint(item.getEndpoint());
            endpoint.setPort(item.getPort());
            endpoint.setUrl(item.getUrl());
            endpoint.setDriver(item.getDriver());
            endpoint.setConnector(item.getConnector());
            // credentialRef 优先；credential 在 ref 为空时补位（凭证只写一次）
            endpoint.setCredentialRef(item.getCredentialRef());
            endpoint.setCredential(item.getCredential());
            endpoint.setSystemType(item.getSystemType());
            endpoint.setHomeUrl(item.getHomeUrl());
            endpoint.setAuthStrategy(item.getAuthStrategy());
            endpoint.setDriverConfig(item.getDriverConfig());
            config.endpointsForWrite().put(entry.getKey(), endpoint);
        }

        for (java.util.Map.Entry<String, MucpProperties.Credential> entry : properties.getCredentials().entrySet()) {
            MucpProperties.Credential item = entry.getValue();
            if (item == null) {
                continue;
            }
            RuntimeConfig.CredentialConfig credential = new RuntimeConfig.CredentialConfig();
            if (item.getType() != null) {
                credential.setType(item.getType());
            }
            credential.setUsername(item.getUsername());
            credential.setSecret(item.getSecret());
            config.credentialsForWrite().put(entry.getKey(), credential);
        }

        config.setConfigPath("spring-boot:" + (properties.getBaseConfig() == null ? "none" : properties.getBaseConfig()));
        // 三层合并 + 端点推断：内置档案 < 公共配置 < 端点
        com.omni.framework.mucp.resolver.ConfigMerger.merge(config);
        config.validate();
        return config;
    }

    private static RuntimeConfig.DriverConfig toDriverConfig(MucpProperties.Driver item) {
        if (item == null || item.getId() == null) {
            return null;
        }
        RuntimeConfig.DriverConfig driver = new RuntimeConfig.DriverConfig();
        driver.setId(item.getId());
        if (item.getClassName() != null) {
            driver.setClassName(item.getClassName());
        }
        if (item.getVersion() != null) {
            driver.setVersion(item.getVersion());
        }
        driver.setDriverClass(item.getDriverClass());
        driver.setDatabaseType(item.getDatabaseType());
        driver.setConnectorType(item.getConnectorType());
        if (item.getSource() != null) {
            driver.setSource(item.getSource());
        }
        driver.setLocation(item.getLocation());
        driver.setSha256(item.getSha256());
        driver.setSignature(item.getSignature());
        driver.setJdbcDriver(item.getJdbcDriver());
        driver.setUsername(item.getUsername());
        driver.setPassword(item.getPassword());
        driver.setSystemTypes(item.getSystemTypes());
        driver.setProtocols(item.getProtocols());
        if (item.getPriority() != null) {
            driver.setPriority(item.getPriority());
        }
        if (item.getEnabled() != null) {
            driver.setEnabled(item.getEnabled());
        }
        driver.setAuthStrategy(item.getAuthStrategy());
        driver.setQuery(item.getQuery());
        driver.setOptions(item.getOptions());
        return driver;
    }

    private static RuntimeConfig loadBase(String source) {
        if (source == null || source.trim().isEmpty()) {
            return new RuntimeConfig();
        }
        String value = source.trim();
        if (value.startsWith("classpath:")) {
            return YamlConfigLoader.loadFromClasspath(value.substring("classpath:".length()));
        }
        if (value.startsWith("file:")) {
            return YamlConfigLoader.load(value.substring("file:".length()));
        }
        return YamlConfigLoader.load(value);
    }
}
