package com.omni.framework.mucp.sample.driver;

import com.omni.framework.mucp.driver.builtin.BuiltinWebDriver;

/**
 * Spring Bean 来源示例：由 @Bean 直接实例化并注入 DriverRegistry，
 * 不需要写 META-INF/services，也不需要 className 反射配置。
 */
public class SpringBeanWebDriver extends BuiltinWebDriver {

    public static final String ID = "spring-bean-web-driver";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String version() {
        return "1.2.0";
    }
}
