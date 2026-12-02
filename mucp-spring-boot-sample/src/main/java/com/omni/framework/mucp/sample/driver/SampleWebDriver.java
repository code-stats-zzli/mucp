package com.omni.framework.mucp.sample.driver;

import com.omni.framework.mucp.catalog.MucpDriverBinding;
import com.omni.framework.mucp.driver.builtin.BuiltinWebDriver;

/**
 * classpath 来源示例：由 application.yml 的 {@code mucpDrivers[].class} 反射加载。
 *
 * <p>这是"换实现"的写法——id 仍是 {@code web-driver}，只把实现类换成示例驱动；
 * 身份（id + connector）写在注解上，配置只能换实现，不能改绑定。</p>
 */
@MucpDriverBinding(id = SampleWebDriver.ID, connector = "web-connector", defaultDriver = true)
public class SampleWebDriver extends BuiltinWebDriver {

    public static final String ID = "web-driver";

    @Override
    public String id() {
        return ID;
    }
}
