package com.omni.framework.mucp.spring;

import com.omni.framework.mucp.DefaultMucpRuntime;
import com.omni.framework.mucp.MucpRuntime;
import com.omni.framework.mucp.RuntimeConfig;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.auth.strategy.DefaultAuthStrategyRegistry;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.driver.DefaultDriverRegistry;
import com.omni.framework.mucp.driver.DriverDescriptor;
import com.omni.framework.mucp.driver.DriverRegistry;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.resolver.ConnectorRegistry;
import com.omni.framework.mucp.resolver.ServiceLoaderConnectorRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.sql.init.SqlInitializationAutoConfiguration;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MUCP 自动装配：连接器注册表与驱动注册表作为两个独立 Bean。
 *
 * <p>ConnectorRegistry 持有统一能力层（web/database/ssh/mail），
 * DriverRegistry 持有 JDBC 式驱动（className@version + connectorType）。
 * 用户自定义同名类型 Bean 即可整体替换。</p>
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(MucpRuntime.class)
@AutoConfigureAfter({DataSourceAutoConfiguration.class, SqlInitializationAutoConfiguration.class})
@EnableConfigurationProperties(MucpProperties.class)
public class MucpAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(RuntimeConfig.class)
    public RuntimeConfig mucpRuntimeConfig(MucpProperties properties,
                                           ObjectProvider<MucpDriverCustomizer> customizers) {
        RuntimeConfig config = MucpConfigAdapter.toRuntimeConfig(properties);
        customizers.orderedStream().forEach(customizer -> customizer.customize(config));
        config.validate();
        return config;
    }

    @Bean
    @ConditionalOnMissingBean(ConnectorRegistry.class)
    public ConnectorRegistry mucpConnectorRegistry(ObjectProvider<MucpConnector> connectors) {
        ConnectorRegistry registry = new ServiceLoaderConnectorRegistry();
        connectors.orderedStream().forEach(registry::register);
        return registry;
    }

    @Bean
    @ConditionalOnMissingBean(DriverRegistry.class)
    @DependsOnDatabaseInitialization
    public DriverRegistry mucpDriverRegistry(RuntimeConfig config,
                                             ObjectProvider<MucpDriver> drivers) {
        DriverRegistry registry = new DefaultDriverRegistry(config);
        // Spring Bean 形式的驱动：同 className@version 覆盖配置/内置驱动，优先级 500
        drivers.orderedStream().forEach(driver -> {
            RuntimeConfig.DriverConfig configBean = new RuntimeConfig.DriverConfig();
            configBean.setId(driver.id());
            configBean.setSource("spring-bean");
            configBean.setClassName(driver.getClass().getName());
            configBean.setVersion("bean");
            configBean.setConnectorType(driver.connectorType());
            configBean.setPriority(500);
            configBean.setSystemTypes(driver.systemTypes());
            configBean.setProtocols(driver.protocols());
            registry.register(new DriverDescriptor(configBean, driver));
        });
        return registry;
    }

    @Bean
    @ConditionalOnMissingBean(DefaultAuthStrategyRegistry.class)
    public DefaultAuthStrategyRegistry mucpAuthStrategyRegistry(RuntimeConfig config,
                                                                ObjectProvider<AuthStrategy> strategies) {
        DefaultAuthStrategyRegistry registry = new DefaultAuthStrategyRegistry(config);
        strategies.orderedStream().forEach(registry::register);
        return registry;
    }

    @Bean
    @ConditionalOnMissingBean(MucpRuntime.class)
    public MucpRuntime mucpRuntime(RuntimeConfig config,
                                   ConnectorRegistry connectorRegistry,
                                   DriverRegistry driverRegistry,
                                   DefaultAuthStrategyRegistry strategyRegistry) {
        return new DefaultMucpRuntime(config, connectorRegistry, driverRegistry, strategyRegistry);
    }
}
