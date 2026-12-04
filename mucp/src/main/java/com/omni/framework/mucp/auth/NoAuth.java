package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.url.MucpUrl;

/**
 * 无认证策略：建连即认证（数据库 / SSH / 邮件）以及"没有域默认"时的最后一段兜底。
 *
 * <p>解析链的末端必须是它，而不是某个具体策略。否则一个没写 auth 的端点会被
 * 送去执行别的域的登录逻辑——那是最难查的一类错误。</p>
 */
public final class NoAuth implements AuthStrategy {

    public static final String ID = "none";
    public static final NoAuth INSTANCE = new NoAuth();

    private NoAuth() {
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public AuthState login(MucpUrl url, Credential credential) {
        return AuthState.none();
    }
}
