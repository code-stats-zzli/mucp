package com.omni.framework.mucp.driver.builtin;

import com.omni.framework.mucp.auth.AuthBroker;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.auth.login.LoginInfo;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.catalog.MucpDriverBinding;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.connector.web.WebSession;
import com.omni.framework.mucp.driver.support.AbstractDriver;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

import java.net.CookieHandler;
import java.net.CookieManager;

/**
 * Web 内置驱动：建 Cookie 容器 → 按策略登录拿授权对象（token / cookie）→ 返回连接。
 *
 * <p>登录与填充都在 {@link AuthStrategy} 里：驱动只按 URL 的唯一 id 取策略、执行
 * {@code login}，把授权对象和策略一起装进句柄；后续每次请求由连接器调
 * {@code strategy.fill} 填进去。驱动自己不写任何 Cookie / token 规则。</p>
 */
@MucpDriverBinding(id = "web-driver", connector = "web-connector", defaultDriver = true)
public class BuiltinWebDriver extends AbstractDriver {

    @Override
    public String id() {
        return "web-driver";
    }

    @Override
    public String connectorType() {
        return "web-connector";
    }

    /** Web 默认驱动类：JDK 内置 HttpURLConnection，无需外部依赖。 */
    @Override
    protected String defaultDriverClass() {
        return "java.net.HttpURLConnection";
    }

    /** 登录后以 Cookie 会话携带认证信息。 */
    @Override
    public String authScheme() {
        return "form-cookie";
    }

    @Override
    protected MucpConnector openConnection(Class<?> driverClass, MucpUrl url, Credential credential)
            throws MucpException {
        CookieManager cookies = new CookieManager();
        CookieHandler.setDefault(cookies);
        WebSession session = new WebSession(cookies);
        AuthBroker broker = authBroker();
        // 通过唯一 id 取策略：登录与后续填充都用同一个策略
        AuthStrategy strategy = broker == null ? null : broker.strategy(url);
        if (url.isMock()) {
            session.login(LoginInfo.of("form-cookie", "mucp-mock-session=1",
                    "tokenref://web/" + url.getHost(), null), strategy);
            return connection(url, session);
        }
        // 登录只在建连时做一次：URL + 凭证 → 真实登录请求 → 授权对象
        LoginInfo info = broker == null || strategy == null
                ? LoginInfo.none() : broker.login(url, credential);
        session.login(info, strategy);
        return connection(url, session);
    }

    @Override
    protected void closeNative(Object nativeHandle) {
        // Cookie 会话由 CookieManager 过期策略管理，无需显式释放
    }
}
