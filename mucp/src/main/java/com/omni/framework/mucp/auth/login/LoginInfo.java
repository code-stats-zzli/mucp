package com.omni.framework.mucp.auth.login;

/**
 * 登录信息：一次登录解析出来的结果，只描述"用什么方案、拿到的值是什么"。
 *
 * <p>它由 login 模板的后置处理产出，交给驱动的建连动作，或由连接器在填充请求时使用。
 * 只有 {@link #getValue()} 是真实值（Cookie 串 / token），仅存内存，绝不写日志。</p>
 */
public final class LoginInfo {

    /** 无登录：建连本身即认证（数据库 / SSH / 邮件默认走这条路）。 */
    public static final String NONE = "none";

    private final String scheme;
    private final String value;
    private final String tokenRef;
    private final String expiresAt;

    private LoginInfo(String scheme, String value, String tokenRef, String expiresAt) {
        this.scheme = scheme;
        this.value = value;
        this.tokenRef = tokenRef;
        this.expiresAt = expiresAt;
    }

    public static LoginInfo of(String scheme, String value, String tokenRef, String expiresAt) {
        return new LoginInfo(scheme, value, tokenRef, expiresAt);
    }

    /** 建连即认证，没有额外的登录信息。 */
    public static LoginInfo none() {
        return new LoginInfo(NONE, null, null, null);
    }

    /** 登录方案：form-cookie / token-header / basic / none。 */
    public String getScheme() { return scheme; }

    /** 真实值：Cookie 串或 token 原文；仅内存使用。 */
    public String getValue() { return value; }

    /** 引用描述（sessionref:// / tokenref://），用于会话记录与展示。 */
    public String getTokenRef() { return tokenRef; }

    public String getExpiresAt() { return expiresAt; }

    /** 是否以 Cookie 方式携带。 */
    public boolean isCookie() {
        return scheme != null && scheme.toLowerCase().contains("cookie");
    }

    /** 是否以 Basic 方式携带（值本身已带 Basic 前缀）。 */
    public boolean isBasic() {
        return scheme != null && scheme.toLowerCase().contains("basic");
    }

    /** 是否有可填充的真实值。 */
    public boolean hasValue() {
        return value != null && !value.trim().isEmpty();
    }

    @Override
    public String toString() {
        return "LoginInfo{" + scheme + ", value=" + (hasValue() ? "******" : "-")
                + ", tokenRef=" + tokenRef + "}";
    }
}
