package com.omni.framework.mucp.sample.driver;

import com.omni.framework.mucp.connector.web.WebConnector;
import com.omni.framework.mucp.message.ConnectorManifest;

import java.util.Arrays;

/**
 * Spring Bean 来源示例：由 @Bean 直接实例化并注入 DriverRegistry，
 * 不需要写 META-INF/services，也不需要 className 反射配置。
 */
public class SpringBeanWebDriver extends WebConnector {

    public static final String ID = "spring-bean-web-driver";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public ConnectorManifest manifest() {
        return SampleManifests.signed(ID, "1.2.0", SpringBeanWebDriver.class.getName(),
                Arrays.asList("https", "http"), Arrays.asList("web"), Arrays.asList("fetchPage"));
    }
}
