package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;

/**
 * 默认携带方式：按方案查表写请求。
 *
 * <p>这里是"五种方案"唯一出现的地方。它不是契约，只是默认实现——自定义策略
 * 换掉 {@link AuthStrategy#carrier()} 就不再经过它。</p>
 */
final class SchemeCarrier implements AuthCarrier {

    static final SchemeCarrier INSTANCE = new SchemeCarrier();

    private static final String COOKIE = "Cookie";
    private static final String AUTHORIZATION = "Authorization";
    private static final String DEFAULT_API_KEY = "X-Api-Key";

    private SchemeCarrier() {
    }

    @Override
    public void carry(AuthRequest request, AuthState state) throws MucpException {
        if (request == null || state == null || !state.present()) {
            return;
        }
        switch (state.scheme()) {
            case COOKIE: {
                // 会话容器已经按目标地址生成了 Cookie 头时以容器为准
                String name = headerOf(state, COOKIE);
                if (!request.hasHeader(name)) {
                    request.header(name, state.value());
                }
                break;
            }
            case BEARER:
                request.header(headerOf(state, AUTHORIZATION), "Bearer " + state.value());
                break;
            case BASIC:
                request.header(headerOf(state, AUTHORIZATION), "Basic " + state.value());
                break;
            case API_KEY:
                request.header(headerOf(state, DEFAULT_API_KEY), state.value());
                break;
            case CUSTOM:
                throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                        "方案 custom 没有默认携带方式，请为策略提供 AuthCarrier");
            case PASSWORD:
            case NONE:
            default:
                break;
        }
    }

    private static String headerOf(AuthState state, String fallback) {
        String configured = state.header();
        return configured == null || configured.trim().isEmpty() ? fallback : configured.trim();
    }
}
