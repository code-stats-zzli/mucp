package com.omni.framework.mucp.auth;

import java.util.Map;

/**
 * 授权填充：把 {@link AuthState} 写进请求头。
 *
 * <p>从策略 SPI 里拆出来的原因：这是"值放哪里"，与"值从哪来"无关。
 * 放在这里以后，自定义策略只回答获取方式，不用再写一遍头的拼装——
 * 也就不会出现"preLogin 造了 Authorization 头、fill 又判断一次 isBasic"这种同一定义写两遍。</p>
 *
 * <p>Cookie 用 {@code putIfAbsent}：会话容器已经按目标地址生成了 Cookie 头时，以容器为准。</p>
 */
public final class RequestAuth {

    private static final String COOKIE = "Cookie";
    private static final String AUTHORIZATION = "Authorization";
    private static final String DEFAULT_API_KEY = "X-Api-Key";

    private RequestAuth() {
    }

    public static void apply(Map<String, String> headers, AuthState state) {
        if (headers == null || state == null || !state.present()) {
            return;
        }
        switch (state.scheme()) {
            case COOKIE:
                headers.putIfAbsent(header(state, COOKIE), state.value());
                break;
            case BEARER:
                headers.put(header(state, AUTHORIZATION), "Bearer " + state.value());
                break;
            case BASIC:
                headers.put(header(state, AUTHORIZATION), "Basic " + state.value());
                break;
            case API_KEY:
                headers.put(header(state, DEFAULT_API_KEY), state.value());
                break;
            case NONE:
            default:
                break;
        }
    }

    private static String header(AuthState state, String fallback) {
        String configured = state.header();
        return configured == null || configured.trim().isEmpty() ? fallback : configured.trim();
    }
}
