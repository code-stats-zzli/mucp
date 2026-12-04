package com.omni.framework.mucp.auth.support;

import com.omni.framework.mucp.auth.AuthStrategy;
import com.omni.framework.mucp.auth.NoAuth;

/**
 * 内置策略：常见场景的默认兜底。
 *
 * <p>每个常量都是"模板 + 默认参数"，一行代码不用写就能用。要变体时不要新增常量，
 * 直接 {@code new FormLoginStrategy("corp-sso", FormLoginOptions.defaults()...)} 或写进配置——
 * 那是同一份实现，只是参数不同。</p>
 */
public final class DefaultAuthStrategies {

    private DefaultAuthStrategies() {
    }

    /** 常规网站：表单登录 → Cookie 会话。 */
    public static final AuthStrategy FORM_COOKIE = new FormLoginStrategy("form-cookie");

    /** API 站点：表单登录 → 响应体 token。 */
    public static final AuthStrategy TOKEN_HEADER = new TokenExchangeStrategy("token-header");

    /** Basic 认证。 */
    public static final AuthStrategy BASIC = new BasicStrategy("basic");

    /** API Key：直接作为头的值，没有登录请求。 */
    public static final AuthStrategy API_KEY = new ApiKeyStrategy("api-key");

    /** 数据库 / SSH：建连即认证。 */
    public static final AuthStrategy PASSWORD = new PasswordStrategy("password");

    /** 邮件：IMAP / POP3 建连即认证。 */
    public static final AuthStrategy IMAP_PASSWORD = new PasswordStrategy("imap-password");

    /** 无认证：解析链末段。 */
    public static final AuthStrategy NONE = NoAuth.INSTANCE;
}
