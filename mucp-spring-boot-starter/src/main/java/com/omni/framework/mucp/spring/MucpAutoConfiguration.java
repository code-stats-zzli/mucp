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
 * MUCP 自动装配。
 *
 * <p>默认提供四个可替换 Bean：RuntimeConfig / DriverRegistry / AuthStrategyRegistry /
 * MucpRuntime。用户自定义同名类型 Bean 即可整体替换（@ConditionalOnMissingBean）。</p>
 *
 * <p>另外自动收集容器中的 MucpDriverCustomizer、AuthStrategy、MucpConnector Bean：
 * 前者参与配置覆盖，后两者直接注入注册表，无需写 META-INF/services。</p>
 *
 * <p>排在 SQL 初始化自动配置之后：database 来源的驱动在构造注册表时就要查驱动表，
 * 必须等 schema.sql / data.sql 执行完毕，否则会报表不存在。</p>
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
    @ConditionalOnMissingBean(DriverRegistry.class)
    @DependsOnDatabaseInitialization
    public DriverRegistry mucpDriverRegistry(RuntimeConfig config) {
        return new DefaultDriverRegistry(config, new ServiceLoaderConnectorRegistry());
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
                                   DriverRegistry driverRegistry,
                                   DefaultAuthStrategyRegistry strategyRegistry,
                                   ObjectProvider<MucpConnector> connectors) {
        // Spring Bean 形式的驱动：同 id 覆盖配置/内置驱动，优先级 500 高于内置兜底。
        connectors.orderedStream().forEach(connector -> {
            RuntimeConfig.DriverConfig descriptor = new RuntimeConfig.DriverConfig();
            descriptor.setId(connector.id());
            descriptor.setSource("spring-bean");
            descriptor.setClassName(connector.getClass().getName());
            descriptor.setVersion("bean");
            descriptor.setPriority(500);
            descriptor.setSystemTypes(connector.systemTypes());
            descriptor.setProtocols(connector.protocols());
            driverRegistry.register(new DriverDescriptor(descriptor, connector));
        });
        return new DefaultMucpRuntime(config, driverRegistry, strategyRegistry);
    }
}
