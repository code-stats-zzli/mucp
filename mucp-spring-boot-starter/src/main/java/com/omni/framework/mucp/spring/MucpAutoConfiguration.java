package com.omni.framework.mucp.spring;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.auth.strategy.DefaultAuthStrategyRegistry;
import com.omni.framework.mucp.builder.MucpConnectorBuilder;
import com.omni.framework.mucp.builder.MucpSessionBuilder;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.catalog.MucpDriverBinding;
import com.omni.framework.mucp.connector.ConnectorSpi;
import com.omni.framework.mucp.driver.DefaultDriverRegistry;
import com.omni.framework.mucp.driver.DriverDescriptor;
import com.omni.framework.mucp.driver.DriverRegistry;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.driver.MucpDriverManager;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.resolver.ConnectorRegistry;
import com.omni.framework.mucp.resolver.ServiceLoaderConnectorRegistry;
import com.omni.framework.mucp.session.DefaultMucpSessionManager;
import com.omni.framework.mucp.session.MucpSessionManager;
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
 * MUCP 自动装配：配置 → 注册表（连接器 / 驱动 / 授权策略）→ 驱动管理器 → 六步编排器 → 会话构建器。
 *
 * <p>装配顺序刻意写死：配置（含 customizer）→ 校验 → 驱动注册（会比对代码侧声明与目录声明）
 * → 编排器。驱动 bean 与代码侧自声明同权，身份仍以 {@code @MucpDriverBinding} 为准，
 * 不允许"按类型猜"。</p>
 *
 * <p>上层应用只需要注入 {@link MucpSessionBuilder}：</p>
 * <pre>{@code
 *   MucpSession session = sessionBuilder.build("mucp:mysql://host:3306/db", props);
 *   session.getConnection().invoke("query", params);
 * }</pre>
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(MucpSessionBuilder.class)
@AutoConfigureAfter({DataSourceAutoConfiguration.class, SqlInitializationAutoConfiguration.class})
@EnableConfigurationProperties(MucpProperties.class)
public class MucpAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(MucpConfig.class)
    public MucpConfig mucpConfig(MucpProperties properties,
                                 Environment environment,
                                 ObjectProvider<MucpDriver> drivers,
                                 ObjectProvider<MucpDriverCustomizer> customizers) {
        MucpConfig config = MucpConfigAdapter.toMucpConfig(properties, environment);
        // Bean 驱动要先登记进目录，端点才能合法引用它（端点解析在下一步就做）
        drivers.orderedStream().forEach(driver -> config.getCatalog().addDriver(specOf(driver)));
        customizers.orderedStream().forEach(customizer -> customizer.customize(config));
        return YamlConfigLoader.finish(config);
    }

    @Bean
    @ConditionalOnMissingBean(ConnectorRegistry.class)
    public ConnectorRegistry mucpConnectorRegistry(ObjectProvider<ConnectorSpi> connectors,
                                                   MucpConfig config) {
        ConnectorRegistry registry = new ServiceLoaderConnectorRegistry(config.runtime());
        connectors.orderedStream().forEach(registry::register);
        config.setConnectorRegistry(registry);
        return registry;
    }

    @Bean
    @ConditionalOnMissingBean(DriverRegistry.class)
    @DependsOnDatabaseInitialization
    public DriverRegistry mucpDriverRegistry(MucpConfig config,
                                             ObjectProvider<MucpDriver> drivers) {
        DefaultDriverRegistry registry = new DefaultDriverRegistry(config, false);
        // Spring Bean 形式的驱动：身份仍取自 @MucpDriverBinding，与代码侧声明同权
        drivers.orderedStream().forEach(driver -> registry.register(descriptor(driver)));
        registry.validate(config.getCatalog());
        config.setDriverRegistry(registry);
        return registry;
    }

    @Bean
    @ConditionalOnMissingBean(DefaultAuthStrategyRegistry.class)
    public DefaultAuthStrategyRegistry mucpAuthStrategyRegistry(MucpConfig config,
                                                                ObjectProvider<AuthStrategy> strategies) {
        DefaultAuthStrategyRegistry registry = new DefaultAuthStrategyRegistry(config);
        strategies.orderedStream().forEach(registry::register);
        config.setAuthStrategyRegistry(registry);
        return registry;
    }

    /** 驱动管理器：LOAD_DRIVER 去重加载 + GET_CONNECTION。 */
    @Bean
    @ConditionalOnMissingBean(MucpDriverManager.class)
    public MucpDriverManager mucpDriverManager(MucpConfig config) {
        return new MucpDriverManager(config);
    }

    /** 内部五步编排器：PARSE → PROBE → VERIFY → LOAD → CONNECT（授权在驱动内完成）。 */
    @Bean
    @ConditionalOnMissingBean(MucpConnectorBuilder.class)
    public MucpConnectorBuilder mucpConnectorBuilder(MucpConfig config,
                                                     MucpDriverManager driverManager) {
        return new MucpConnectorBuilder(config, driverManager);
    }

    /** 会话管理器：会话是本层的职责，不属于建连流程。 */
    @Bean
    @ConditionalOnMissingBean(MucpSessionManager.class)
    public MucpSessionManager mucpSessionManager(MucpConfig config) {
        return new DefaultMucpSessionManager(config);
    }

    /** 顶层入口：用户唯一需要注入的 Builder，一行 build(url, props) 拿会话与活连接。 */
    @Bean
    @ConditionalOnMissingBean(MucpSessionBuilder.class)
    public MucpSessionBuilder mucpSessionBuilder(MucpConnectorBuilder connectorBuilder,
                                                 MucpSessionManager sessionManager) {
        return new MucpSessionBuilder(connectorBuilder, sessionManager);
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
