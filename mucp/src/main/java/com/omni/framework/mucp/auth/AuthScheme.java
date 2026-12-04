package com.omni.framework.mucp.auth;

import java.util.Locale;

/**
 * 授权方案：认证信息在请求里的携带方式。
 *
 * <p>它是"值放哪里"，不是"值从哪来"——后者由 {@link AuthStrategy} 回答。
 * 两者拆开以后，自定义策略只需要产出一个值，携带方式由 {@link AuthCarrier} 处理
 * （缺省按方案查表，特殊约定由策略自带）。</p>
 *
 * <p>解析是<b>精确匹配</b>：未知值直接报错，不做前缀/包含猜测。
 * 猜错的代价是一次静默的未授权请求，比启动期报错难查得多。</p>
 */
public enum AuthScheme {

    /** Cookie 会话：认证信息在会话 Cookie 容器里，由连接器统一生成 Cookie 头。 */
    COOKIE("form-cookie"),

    /** Bearer token：{@code Authorization: Bearer <token>}。 */
    BEARER("token-header"),

    /** Basic：{@code Authorization: Basic <base64>}，值只存 base64，前缀由填充器补。 */
    BASIC("basic"),

    /** API Key：放到自定义头里，默认 {@code X-Api-Key}。 */
    API_KEY("api-key"),

    /** 凭据在原生协议内传递（数据库口令 / SSH 密码 / 邮箱授权码），没有可填充的请求头。 */
    PASSWORD("password"),

    /** 自定义携带方式：由策略提供的 {@link AuthCarrier} 决定，默认携带方式会拒绝执行。 */
    CUSTOM("custom"),

    /** 无登录信息：建连即认证，或明确不认证。 */
    NONE("none");

    private final String code;

    AuthScheme(String code) {
        this.code = code;
    }

    /** 展示与配置使用的字符串形式。 */
    public String code() {
        return code;
    }

    /**
     * 按 code 或枚举名精确解析。
     *
     * @return 解析结果；{@code null} / 空串返回 {@link #NONE}
     * @throws IllegalArgumentException 未知取值（配置拼错应当在启动期就暴露）
     */
    public static AuthScheme of(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return NONE;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        for (AuthScheme scheme : values()) {
            if (scheme.code.equals(value) || scheme.name().toLowerCase(Locale.ROOT).equals(value)) {
                return scheme;
            }
        }
        throw new IllegalArgumentException("未知授权方案: " + raw);
    }
}
