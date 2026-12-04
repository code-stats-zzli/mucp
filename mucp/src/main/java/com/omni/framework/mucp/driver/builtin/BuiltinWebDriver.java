package com.omni.framework.mucp.driver.builtin;

import com.omni.framework.mucp.auth.AuthScheme;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.auth.login.LoginInfo;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.catalog.MucpDriverBinding;
import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.connector.web.WebSession;
import com.omni.framework.mucp.driver.support.AbstractDriver;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * Web 内置驱动：建独立会话容器 → 按策略登录拿授权对象 → 返回连接。
 *
 * <p>登录与填充都在 {@link AuthStrategy} 里：驱动只按 URL 的唯一 id 取策略、执行
 * {@code login}，把授权对象、策略与凭证装进句柄；后续每次请求由连接器从
 * 会话 Cookie 容器生成 Cookie 头、按策略填充 token 头。驱动里没有一行 Cookie / token 规则。</p>
 *
 * <p>这里不设置 {@code CookieHandler.setDefault}：会话容器属于本连接，
 * 全局状态会让并发连接互相污染。</p>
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

    @Override
    protected MucpConnection openConnection(Class<?> driverClass, MucpUrl url, Credential credential)
            throws MucpException {
        WebSession session = new WebSession(url);
        // 通过唯一 id 取策略：登录与后续填充、续期都用同一个策略
        AuthStrategy strategy = authStrategies() == null ? null : authStrategies().strategy(url);

        if (runtime().isMock()) {
            session.login(LoginInfo.of(AuthScheme.COOKIE, "mucp-mock-session=1",
                    "tokenref://web/" + url.getHost(), 0L), strategy, credential);
            return connection(url, session);
        }
        // 登录只在建连时做一次：URL + 凭证 → 真实登录请求 → 授权对象
        LoginInfo info = strategy == null ? LoginInfo.none() : strategy.login(url, credential);
        session.login(info == null ? LoginInfo.none() : info, strategy, credential);
        return connection(url, session);
    }

    @Override
    protected void closeNative(Object nativeHandle) {
        // Cookie 会话随句柄一起释放，无需显式关闭
    }
}
