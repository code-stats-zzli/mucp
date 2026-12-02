package com.omni.framework.mucp.sample;

import com.omni.framework.mucp.RuntimeConfig;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.sample.auth.BeanTokenStrategy;
import com.omni.framework.mucp.sample.driver.SampleDbDriver;
import com.omni.framework.mucp.sample.driver.SpringBeanWebDriver;
import com.omni.framework.mucp.spring.MucpDriverCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 编程式示例：Spring Bean 驱动 + {@link MucpDriverCustomizer} 覆盖。
 *
 * <p>customizer 在配置合并完成、驱动注册之前执行，用于"配置算不出来"的覆盖：
 * 运行时计算的签名、根据环境决定型号端口、把某个驱动设成默认等。</p>
 */
@Configuration(proxyBeanMethods = false)
public class SampleDriverConfiguration {

    /** Spring Bean 驱动：注解声明身份，starter 自动注册，source=spring-bean。 */
    @Bean
    public SpringBeanWebDriver springBeanWebDriver() {
        return new SpringBeanWebDriver();
    }

    /** Spring Bean 授权策略：starter 自动收集，可持有其他 Bean 依赖。 */
    @Bean
    public BeanTokenStrategy beanTokenStrategy() {
        return new BeanTokenStrategy();
    }

    /** 编程式覆盖：加一个 classpath 驱动、改一条指纹、把一个内置型号的端口改掉。 */
    @Bean
    public MucpDriverCustomizer sampleCustomizer() {
        return new MucpDriverCustomizer() {
            @Override
            public void customize(RuntimeConfig config) {
                MucpCatalog catalog = config.getCatalog();

                // 1) 加一个 classpath 驱动（与写在 application.yml 里等价，只是来源是代码）
                MucpCatalog.Driver driver = new MucpCatalog.Driver();
                driver.setId(SampleDbDriver.ID);
                driver.setConnectorId("database-connector");
                driver.setClassName(SampleDbDriver.class.getName());
                driver.setSource("classpath");
                catalog.addDriver(driver);

                // 2) 覆盖型号字段：内网门户固定 7001
                MucpCatalog.System portal = catalog.system("web-connector", "internal-portal");
                if (portal != null) {
                    portal.setPorts(java.util.Collections.singletonList(7001));
                }
            }
        };
    }
}
