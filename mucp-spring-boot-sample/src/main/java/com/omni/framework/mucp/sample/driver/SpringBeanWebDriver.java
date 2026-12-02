package com.omni.framework.mucp.sample.driver;

import com.omni.framework.mucp.catalog.MucpDriverBinding;
import com.omni.framework.mucp.driver.builtin.BuiltinWebDriver;

/**
 * Spring Bean 来源示例：由 {@code @Bean} 直接注入注册表，不写 META-INF/services，
 * 也不写 className 反射配置；身份同样来自 {@link MucpDriverBinding}。
 */
@MucpDriverBinding(id = SpringBeanWebDriver.ID, connector = "web-connector")
public class SpringBeanWebDriver extends BuiltinWebDriver {

    public static final String ID = "spring-bean-web-driver";

    @Override
    public String id() {
        return ID;
    }
}
