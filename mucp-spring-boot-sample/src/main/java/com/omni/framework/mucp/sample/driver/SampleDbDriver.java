package com.omni.framework.mucp.sample.driver;

import com.omni.framework.mucp.catalog.MucpDriverBinding;
import com.omni.framework.mucp.driver.builtin.BuiltinDatabaseDriver;

/**
 * 自定义数据库驱动示例：一个驱动服务所有数据库型号，具体 JDBC 类名由型号的版本段给出。
 */
@MucpDriverBinding(id = SampleDbDriver.ID, connector = "database-connector")
public class SampleDbDriver extends BuiltinDatabaseDriver {

    public static final String ID = "sample-db-driver";

    @Override
    public String id() {
        return ID;
    }
}
