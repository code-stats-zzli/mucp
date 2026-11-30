package com.omni.framework.mucp.sample.driver;

import com.omni.framework.mucp.connector.web.WebConnector;
import com.omni.framework.mucp.message.ConnectorManifest;

import java.util.Arrays;

/**
 * classpath 来源示例：实现 SPI（此处继承内置 Web 连接器以复用真实 HTTP 逻辑），
 * 只换 id / manifest 即可作为新驱动被反射加载。
 */
public class SampleWebDriver extends WebConnector {

    public static final String ID = "sample-web-driver";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public ConnectorManifest manifest() {
        return SampleManifests.signed(ID, "2.1.0", SampleWebDriver.class.getName(),
                Arrays.asList("https", "http"), Arrays.asList("web"), Arrays.asList("fetchPage"));
    }
}
