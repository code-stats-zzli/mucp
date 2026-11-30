package com.omni.framework.mucp.sample.driver;

import com.omni.framework.mucp.connector.database.DatabaseConnector;
import com.omni.framework.mucp.message.ConnectorManifest;

import java.util.Arrays;

/** database 来源示例：驱动行从 H2 的 mucp_driver 表读出后按 class_name 反射实例化。 */
public class SampleDbDriver extends DatabaseConnector {

    public static final String ID = "db-web-driver";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public ConnectorManifest manifest() {
        return SampleManifests.signed(ID, "3.0.0", SampleDbDriver.class.getName(),
                Arrays.asList("https", "http"), Arrays.asList("web"), Arrays.asList("fetchPage", "query"));
    }
}
