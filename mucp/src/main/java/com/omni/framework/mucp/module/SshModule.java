package com.omni.framework.mucp.module;

import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.auth.strategy.DefaultAuthStrategies;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.driver.builtin.BuiltinSshDriver;

/** SSH 域声明：建连即认证，默认型号 linux。 */
public final class SshModule implements ConnectorModule {

    @Override
    public String connector() {
        return "ssh-connector";
    }

    @Override
    public String defaultSystem() {
        return "linux";
    }

    @Override
    public MucpDriver driver() {
        return new BuiltinSshDriver();
    }

    @Override
    public AuthStrategy auth() {
        return DefaultAuthStrategies.PASSWORD;
    }
}
