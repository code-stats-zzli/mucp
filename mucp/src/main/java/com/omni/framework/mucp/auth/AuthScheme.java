package com.omni.framework.mucp.auth;

/**
 * 授权方案：认证信息在请求里的携带方式。
 *
 * <p>用枚举而不是字符串，是因为"怎么携带"决定了填充逻辑，必须穷举、可编译期检查。
 * 之前用 {@code scheme.contains("cookie")} 判断，改名、拼错、大小写都会静默走错分支。
 * 字符串形式只保留在展示与配置层（{@link #code()}、{@link #of(String)}）。</p>
 */
public enum AuthScheme {

    /** Cookie 会话：认证信息在会话 Cookie 容器里，由连接器统一生成 Cookie 头。 */
    COOKIE("form-cookie"),

    /** Bearer token：{@code Authorization: Bearer <token>}。 */
    BEARER("token-header"),

    /** Basic：{@code Authorization: Basic <base64>}。 */
    BASIC("basic"),

    /** 无登录信息：建连即认证（数据库 / SSH / 邮件默认走这条）。 */
    NONE("none");

    private final String code;

    AuthScheme(String code) {
        this.code = code;
    }

    /** 展示与配置使用的字符串形式。 */
    public String code() {
        return code;
    }

    /** 从策略 id 或配置值解析；未知值按 Bearer 处理（自定义 token 头最常见）。 */
    public static AuthScheme of(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return NONE;
        }
        String value = raw.trim().toLowerCase();
        if (value.contains("cookie")) {
            return COOKIE;
        }
        if (value.contains("basic")) {
            return BASIC;
        }
        if (value.contains("none") || value.contains("password") || value.contains("key")) {
            return NONE;
        }
        return BEARER;
    }
}
