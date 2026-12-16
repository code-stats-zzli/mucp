package com.omni.framework.mucp.auth.cas;

import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;

import java.util.Map;

/** 默认浏览器适配器：明确拒绝，提示走纯 HTTP 或注入真实实现。 */
public final class NoOpBrowserAdapter implements BrowserAdapter {

    @Override
    public String id() { return "none"; }

    @Override
    public LoginFields render(String loginUrl, Map<String, String> seed) throws MucpException {
        throw new MucpException(MucpErrorCode.MUCP_AUTH_FAILED,
                "登录页需要 JS 渲染，但未配置 BrowserAdapter；请注入无头浏览器实现或改用纯 HTTP 兼容的 CAS 站点");
    }
}
