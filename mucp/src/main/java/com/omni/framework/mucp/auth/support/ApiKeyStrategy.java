package com.omni.framework.mucp.auth.support;

import com.omni.framework.mucp.auth.AuthScheme;
import com.omni.framework.mucp.auth.AuthState;
import com.omni.framework.mucp.auth.AuthStrategy;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * API Key：凭证本身就是可用的 key，不需要登录请求，也不存在过期。
 *
 * <p>它不继承 {@link AbstractAuthStrategy}——没有前置、执行、后置三步可模板化。
 * 这是"实现 SPI 一个方法"的最小样例：约二十行，没有任何头拼装。</p>
 */
public class ApiKeyStrategy implements AuthStrategy {

    private final String id;
    private final String headerName;

    public ApiKeyStrategy(String id) {
        this(id, null);
    }

    public ApiKeyStrategy(String id, String headerName) {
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
    public AuthState login(MucpUrl url, Credential credential) {
        if (credential == null || !credential.hasSecret()) {
            return AuthState.none();
        }
        return AuthState.of(AuthScheme.API_KEY, credential.getSecret(), headerName,
                "tokenref://apikey/" + (url == null ? "unknown" : url.getHost()), 0L);
    }
}
