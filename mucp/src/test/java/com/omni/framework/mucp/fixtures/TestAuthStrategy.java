package com.omni.framework.mucp.fixtures;

import com.omni.framework.mucp.auth.strategy.AbstractAuthStrategy;

/** 测试用自定义授权方案：验证 authStrategies className 反射加载路径。 */
public class TestAuthStrategy extends AbstractAuthStrategy {

    public static final String ID = "test-oauth2";

    @Override
    public String id() {
        return ID;
    }
}
