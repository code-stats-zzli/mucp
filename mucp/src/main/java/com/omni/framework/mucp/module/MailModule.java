package com.omni.framework.mucp.module;

import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.auth.strategy.DefaultAuthStrategies;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.driver.builtin.BuiltinMailDriver;

/** 邮件域声明：建连即认证（IMAP 口令），默认型号 generic-imaps。 */
public final class MailModule implements ConnectorModule {

    @Override
    public String connector() {
        return "mail-connector";
    }

    @Override
    public String defaultSystem() {
        return "generic-imaps";
    }

    @Override
    public MucpDriver driver() {
        return new BuiltinMailDriver();
    }

    @Override
    public AuthStrategy auth() {
        return DefaultAuthStrategies.IMAP_PASSWORD;
    }
}
