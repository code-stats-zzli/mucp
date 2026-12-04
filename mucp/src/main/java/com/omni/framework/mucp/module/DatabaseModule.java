package com.omni.framework.mucp.module;

import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.auth.strategy.DefaultAuthStrategies;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.driver.builtin.BuiltinDatabaseDriver;

/** 数据库域声明：建连即认证，默认型号 mysql。 */
public final class DatabaseModule implements ConnectorModule {

    @Override
    public String connector() {
        return "database-connector";
    }

    @Override
    public String defaultSystem() {
        return "mysql";
    }

    @Override
    public MucpDriver driver() {
        return new BuiltinDatabaseDriver();
    }

    @Override
    public AuthStrategy auth() {
        return DefaultAuthStrategies.PASSWORD;
    }
}
