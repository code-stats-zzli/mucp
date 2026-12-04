package com.omni.framework.mucp.connector.web;

import com.omni.framework.mucp.auth.AuthScheme;
import com.omni.framework.mucp.auth.AuthState;
import com.omni.framework.mucp.auth.AuthStrategy;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

import java.net.CookieManager;
import java.net.CookieStore;
import java.net.HttpCookie;
import java.net.URI;
import java.util.List;

/**
 * Web 会话句柄：每个连接一个独立 Cookie 容器 + 授权态 + 续期入口。
 *
 * <p>Cookie 只走一条通道：登录拿到的 Set-Cookie 写入本会话的 {@link CookieStore}，
 * 每次请求由连接器从这里生成 {@code Cookie} 头。不再调用
 * {@code CookieHandler.setDefault}——那是 JVM 全局状态，并发连接会互相串号。</p>
 *
 * <p>授权态放在句柄里而不是连接对象里，是为了让续期自然发生：401 或过期时重新登录，
 * 只更新句柄，连接对象仍是同一个完整连接。连接通过 {@link #authState()} 读到最新态。</p>
 */
public class WebSession {

    private final MucpUrl url;
    private final CookieManager cookies = new CookieManager();
    private volatile AuthState authState = AuthState.none();
    private volatile AuthStrategy strategy;
    private volatile Credential credential;

    public WebSession(MucpUrl url) {
        this.url = url;
    }

    public CookieStore cookieStore() {
        return cookies.getCookieStore();
    }

    /** 建连时写入：授权态 + 策略 + 凭证（续期要用），并把 Cookie 收进会话容器。 */
    public void login(AuthState state, AuthStrategy strategy, Credential credential) {
        this.authState = state == null ? AuthState.none() : state;
        this.strategy = strategy;
        this.credential = credential;
        absorb(authState);
    }

    /** 续期后更新授权态；不重新建连、不换句柄。 */
    public void refresh(AuthState state) {
        this.authState = state == null ? AuthState.none() : state;
        absorb(authState);
    }

    /** 当前授权态；未登录时为 {@link AuthState#none()}。 */
    public AuthState authState() {
        return authState;
    }

    /**
     * 重新登录：授权过期或请求被拒时调用。
     *
     * @return 新的授权态；没有策略时保留原值
     */
    public AuthState renew() throws MucpException {
        AuthStrategy current = strategy;
        if (current == null) {
            return authState;
        }
        AuthState renewed = current.renew(url, credential, authState);
        if (renewed != null) {
            refresh(renewed);
        }
        return renewed;
    }

    /** 是否该主动续期：有值、有策略、且已过期。 */
    public boolean needsRenewal() {
        AuthState current = authState;
        return strategy != null && current.present() && current.expired();
    }

    public AuthStrategy strategy() {
        return strategy;
    }

    public Credential credential() {
        return credential;
    }

    /**
     * 生成目标地址的 Cookie 头；容器里没有时退回登录时解析出的 Cookie 串。
     *
     * @return Cookie 头值；没有可用 Cookie 时返回 {@code null}
     */
    public String cookieHeader(String target) {
        try {
            List<HttpCookie> matched = cookieStore().get(URI.create(target));
            StringBuilder header = new StringBuilder();
            for (HttpCookie cookie : matched) {
                if (cookie.hasExpired()) {
                    continue;
                }
                if (header.length() > 0) {
                    header.append("; ");
                }
                header.append(cookie.getName()).append('=').append(cookie.getValue());
            }
            if (header.length() > 0) {
                return header.toString();
            }
        } catch (RuntimeException ignored) {
            // 目标地址非法或容器不可用：退回登录值
        }
        AuthState current = authState;
        return current.scheme() == AuthScheme.COOKIE && current.present() ? current.value() : null;
    }

    /** 把授权态里的 Cookie 对写进本会话容器（域与路径由容器按 origin 归属）。 */
    private void absorb(AuthState state) {
        if (state == null || state.scheme() != AuthScheme.COOKIE || !state.present()) {
            return;
        }
        URI origin = origin();
        for (String pair : state.value().split(";")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String name = pair.substring(0, eq).trim();
            String value = pair.substring(eq + 1).trim();
            if (name.isEmpty()) {
                continue;
            }
            try {
                cookieStore().add(origin, new HttpCookie(name, value));
            } catch (RuntimeException ignored) {
                // 单个非法 cookie 不影响其余
            }
        }
    }

    private URI origin() {
        String protocol = url.getPort() != null && url.getPort() == 443 ? "https" : "http";
        String port = url.getPort() == null ? "" : ":" + url.getPort();
        return URI.create(protocol + "://" + url.getHost() + port + "/");
    }
}
