package com.omni.framework.mucp.sample.driver;

import com.omni.framework.mucp.driver.builtin.BuiltinDatabaseDriver;

/**
 * database 来源示例：驱动行从 mucp_driver 表读出后按 class_name 反射实例化。
 * 关联 database-connector 连接器，负责连接与授权，与能力层彻底分离。
 */
public class SampleDbDriver extends BuiltinDatabaseDriver {

    public static final String ID = "db-web-driver";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String version() {
        return "3.0.0";
    }

    @Override
    public String connectorType() {
        return "database-connector";
    }
}
