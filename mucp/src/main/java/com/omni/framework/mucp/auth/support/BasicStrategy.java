package com.omni.framework.mucp.auth.support;

import com.omni.framework.mucp.auth.AuthScheme;
import com.omni.framework.mucp.auth.AuthState;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.auth.handshake.LoginForm;
import com.omni.framework.mucp.auth.handshake.LoginResponse;
import com.omni.framework.mucp.url.MucpUrl;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Basic 认证：一次探测请求带上 {@code Authorization: Basic <base64>}。
 *
 * <p>授权态里只存 base64，不存 {@code "Basic "} 前缀——前缀由 {@code RequestAuth} 统一补。
 * 这样同一个值不会被拼两次。</p>
 */
public class BasicStrategy extends AbstractAuthStrategy {

    private final String id;
    private final String headerName;

    public BasicStrategy(String id) {
        this(id, null);
    }

    public BasicStrategy(String id, String headerName) {
        this.id = id;
        this.headerName = headerName;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public boolean highRisk() {
        return true;
    }

    @Override
    protected LoginForm preLogin(MucpUrl url, Credential credential) {
        if (credential == null || !credential.hasSecret()) {
            return null;
        }
        String plain = credential.getUsername() + ":" + credential.getSecret();
        String encoded = Base64.getEncoder().encodeToString(plain.getBytes(StandardCharsets.UTF_8));
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put(headerName == null ? "Authorization" : headerName, "Basic " + encoded);
        return new LoginForm(loginUrl(url), "GET", null, null, headers);
    }

    @Override
    protected AuthState postLogin(LoginForm form, LoginResponse response) {
        String value = form.getHeaders().get(headerName == null ? "Authorization" : headerName);
        if (value == null) {
            return AuthState.none();
        }
        String encoded = value.startsWith("Basic ") ? value.substring(6) : value;
        return AuthState.of(AuthScheme.BASIC, encoded, headerName,
                "tokenref://basic/" + host(form.getUrl()), 0L);
    }
}
