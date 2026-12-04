package com.omni.framework.mucp.auth.support;

import com.omni.framework.mucp.auth.AuthScheme;
import com.omni.framework.mucp.auth.AuthState;
import com.omni.framework.mucp.auth.handshake.LoginForm;
import com.omni.framework.mucp.auth.handshake.LoginResponse;

/**
 * API 站点换 token：前置沿用表单 POST，后置只认响应体里的 token，不取 Cookie。
 *
 * <p>与 {@link FormLoginStrategy} 只差后置一步，所以只是覆写一个钩子。</p>
 */
public class TokenExchangeStrategy extends FormLoginStrategy {

    public TokenExchangeStrategy(String id) {
        super(id);
    }

    public TokenExchangeStrategy(String id, FormLoginOptions options) {
        super(id, options);
    }

    @Override
    protected AuthState postLogin(LoginForm form, LoginResponse response) {
        String token = extractToken(response.getBody());
        if (token == null) {
            return AuthState.none();
        }
        return AuthState.of(AuthScheme.BEARER, token, options().headerName(),
                tokenRef(AuthScheme.BEARER, form.getUrl()), expiryOf(response));
    }
}
