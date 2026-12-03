package com.omni.framework.mucp.spring;

import com.omni.framework.mucp.DefaultMucpRuntime;
import com.omni.framework.mucp.McpConfig;
import com.omni.framework.mucp.MucpRuntime;
import com.omni.framework.mucp.RuntimeConfig;
import com.omni.framework.mucp.builder.McpSessionBuilder;
import com.omni.framework.mucp.builder.MucpConnectorBuilder;
import com.omni.framework.mucp.driver.MucpDriverManager;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.auth.strategy.DefaultAuthStrategyRegistry;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.catalog.MucpDriverBinding;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.driver.DefaultDriverRegistry;
import com.omni.framework.mucp.driver.DriverDescriptor;
import com.omni.framework.mucp.driver.DriverRegistry;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.resolver.ConnectorRegistry;
import com.omni.framework.mucp.resolver.ServiceLoaderConnectorRegistry;
import com.omni.framework.mucp.util.YamlConfigLoader;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.sql.init.SqlInitializationAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;

/**
 * MUCP 自动装配：连接器注册表 + 驱动注册表 + 授权策略注册表 + 运行时。
 *
 * <p>装配顺序刻意写死：配置（含 customizer）→ 校验 → 驱动注册（会比对代码侧声明
 * 与目录声明）→ 运行时。驱动 bean 与代码侧自声明同权，身份仍以 {@code @MucpDriverBinding}
 * 为准，不允许"按类型猜"。</p>
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(MucpRuntime.class)
@AutoConfigureAfter({DataSourceAutoConfiguration.class, SqlInitializationAutoConfiguration.class})
@EnableConfigurationProperties(MucpProperties.class)
public class MucpAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(RuntimeConfig.class)
    public RuntimeConfig mucpRuntimeConfig(MucpProperties properties,
                                           Environment environment,
                                           ObjectProvider<MucpDriver> drivers,
                                           ObjectProvider<MucpDriverCustomizer> customizers) {
        RuntimeConfig config = MucpConfigAdapter.toRuntimeConfig(properties, environment);
        // Bean 驱动要先登记进目录，端点才能合法引用它（端点解析在下一步就做）
        drivers.orderedStream().forEach(driver -> config.getCatalog().addDriver(specOf(driver)));
        customizers.orderedStream().forEach(customizer -> customizer.customize(config));
        return YamlConfigLoader.finish(config);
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
        DefaultDriverRegistry registry = new DefaultDriverRegistry(config, false);
        // Spring Bean 形式的驱动：身份仍取自 @MucpDriverBinding，与代码侧声明同权
        drivers.orderedStream().forEach(driver -> registry.register(descriptor(driver)));
        registry.validate(config.getCatalog());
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

    /** JDBC 式门面：配置容器持有运行时配置 + 全部注册器。 */
    @Bean
    @ConditionalOnMissingBean(McpConfig.class)
    public McpConfig mucpMcpConfig(RuntimeConfig config,
                                   ConnectorRegistry connectorRegistry,
                                   DriverRegistry driverRegistry,
                                   DefaultAuthStrategyRegistry strategyRegistry) {
        return new McpConfig(config, connectorRegistry, driverRegistry, strategyRegistry);
    }

    /** 驱动管理器：LOAD_DRIVER 去重加载 + getConnection。 */
    @Bean
    @ConditionalOnMissingBean(MucpDriverManager.class)
    public MucpDriverManager mucpDriverManager(McpConfig mcpConfig) {
        return new MucpDriverManager(mcpConfig);
    }

    /** 内部六步编排器。 */
    @Bean
    @ConditionalOnMissingBean(MucpConnectorBuilder.class)
    public MucpConnectorBuilder mucpConnectorBuilder(McpConfig mcpConfig,
                                                     MucpDriverManager driverManager) {
        return new MucpConnectorBuilder(mcpConfig, driverManager,
                new com.omni.framework.mucp.session.DefaultMucpSessionManager(mcpConfig));
    }

    /** 顶层入口：用户唯一需要注入的 Builder，一行 build(url, props) 拿活连接。 */
    @Bean
    @ConditionalOnMissingBean(McpSessionBuilder.class)
    public McpSessionBuilder mucpSessionBuilder(McpConfig mcpConfig,
                                                MucpConnectorBuilder connectorBuilder) {
        return new McpSessionBuilder(mcpConfig, connectorBuilder);
    }

    /** 驱动 Bean 必须显式声明 id 与 connector，否则启动失败。 */
    private static DriverDescriptor descriptor(MucpDriver driver) {
        return new DriverDescriptor(specOf(driver), driver);
    }

    private static MucpCatalog.Driver specOf(MucpDriver driver) {
        Class<?> type = ClassUtils.getUserClass(driver);
        MucpDriverBinding binding = type.getAnnotation(MucpDriverBinding.class);
        if (binding == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动 Bean " + type.getName()
                            + " 未使用 @MucpDriverBinding 声明 id 与 connector");
        }
        MucpCatalog.Driver spec = new MucpCatalog.Driver();
        spec.setId(binding.id());
        spec.setConnectorId(binding.connector());
        spec.setClassName(type.getName());
        spec.setSource("spring-bean");
        spec.setDefaultDriver(binding.defaultDriver());
        return spec;
    }
}
