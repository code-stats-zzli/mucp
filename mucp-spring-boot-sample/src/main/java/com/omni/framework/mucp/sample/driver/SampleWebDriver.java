package com.omni.framework.mucp.sample.driver;

import com.omni.framework.mucp.driver.builtin.BuiltinWebDriver;

/**
 * classpath 来源示例：驱动实现 MucpDriver（此处继承内置 Web 驱动复用真实 HTTP 逻辑），
 * 以 className + version 被反射加载，关联 web-connector 连接器。
 */
public class SampleWebDriver extends BuiltinWebDriver {

    public static final String ID = "sample-web-driver";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String version() {
        return "2.1.0";
    }
}
