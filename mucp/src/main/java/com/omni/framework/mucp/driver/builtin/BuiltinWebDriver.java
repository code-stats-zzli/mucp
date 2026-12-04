package com.omni.framework.mucp.driver.builtin;

import com.omni.framework.mucp.auth.AuthContext;
import com.omni.framework.mucp.auth.AuthScheme;
import com.omni.framework.mucp.auth.AuthState;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.catalog.MucpDriverBinding;
import com.omni.framework.mucp.connector.web.WebSession;
import com.omni.framework.mucp.driver.support.AbstractDriver;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

import java.util.function.Supplier;

/**
 * Web 内置驱动：建独立会话容器，登录交给骨架的授权步骤。
 *
 * <p>登录本身在 {@link com.omni.framework.mucp.auth.AuthStrategy} 里，由
 * {@link AbstractDriver#authenticate} 统一执行；本驱动只补一件 Web 特有的事——
 * 把授权态装进 Cookie 容器，并让连接读到容器里的最新态（见 {@link #adopt}）。</p>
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

    /** 只建容器：Cookie 要有地方放，登录由骨架的 AUTH 步骤完成。 */
    @Override
    protected Object openNative(Class<?> driverClass, MucpUrl url, Credential credential) {
        return new WebSession(url);
    }

    /** mock 不发起真实登录，其余交给骨架的默认授权流程。 */
    @Override
    protected Supplier<AuthContext> authenticate(MucpUrl url, Credential credential, Object handle)
            throws MucpException {
        if (runtime().isMock()) {
            AuthState mock = AuthState.of(AuthScheme.COOKIE, "mucp-mock-session=1",
                    "tokenref://web/" + url.getHost(), 0L);
            return adopt(handle, AuthContext.login(mock, null), credential);
        }
        return super.authenticate(url, credential, handle);
    }

    /**
     * Web 特有：授权态活在本连接的容器里。
     * 这里只把状态读源和回填出口接到上下文上——续期本身由 {@link AuthContext#renew()} 完成，
     * 连接器不需要认识会话容器。
     */
    @Override
    protected Supplier<AuthContext> adopt(Object handle, AuthContext auth, Credential credential) {
        WebSession session = (WebSession) handle;
        session.login(auth.snapshot(), auth.strategy(), credential);
        AuthContext live = auth.with(session::authState, session::refresh);
        return () -> live;
    }

    @Override
    protected void closeNative(Object nativeHandle) {
        // Cookie 会话随句柄一起释放，无需显式关闭
    }
}
