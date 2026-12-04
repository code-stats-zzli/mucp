package com.omni.framework.mucp.connector.support;

import com.omni.framework.mucp.RuntimeOptions;
import com.omni.framework.mucp.auth.login.LoginAware;
import com.omni.framework.mucp.auth.login.LoginInfo;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.connector.ConnectorSpi;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.message.SystemDescriptor;
import com.omni.framework.mucp.probe.ProbeReport;
import com.omni.framework.mucp.url.MucpUrl;
import com.omni.framework.mucp.util.Ids;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 默认活连接：原生句柄 + 授权态 + 能力层。
 *
 * <p>授权态不在这里复制一份：它活在原生句柄里（如 {@code WebSession}），本类只读。
 * 这样续期（401 重登、令牌刷新）只更新句柄，连接对象无需"重新授权"，
 * 也不会出现两个地方各存一份 token 而不一致。</p>
 *
 * <p>探测结论同样不另存：它已经写进 URL（{@link ProbeReport}），
 * {@link #system()} 按需还原，驱动与连接器看到的是同一份。</p>
 */
public class DefaultMucpConnector implements MucpConnector {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultMucpConnector.class);

    private final String id = Ids.requestId().replace("req_", "conn_");
    private final MucpUrl url;
    private final Object nativeHandle;
    private final MucpDriver driver;
    private final ConnectorSpi capability;
    private final RuntimeOptions runtime;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private volatile MucpSession session;

    public DefaultMucpConnector(MucpUrl url, Object nativeHandle, MucpDriver driver,
                                ConnectorSpi capability, RuntimeOptions runtime) {
        this.url = url;
        this.nativeHandle = nativeHandle;
        this.driver = driver;
        this.capability = capability;
        this.runtime = runtime == null ? new RuntimeOptions() : runtime;
    }

    @Override
    public String id() { return id; }

    @Override
    public MucpUrl url() { return url; }

    @Override
    public Endpoint endpoint() { return url.endpoint(); }

    @Override
    public String systemType() { return url.getSystemType(); }

    @Override
    public String connectorType() { return url.getConnectorId(); }

    @Override
    public SystemDescriptor system() { return ProbeReport.read(url); }

    @Override
    public String authScheme() {
        LoginInfo login = login();
        return login == null ? "none" : login.getScheme();
    }

    @Override
    public LoginInfo authInfo() { return login(); }

    @Override
    public AuthStrategy authStrategy() {
        return nativeHandle instanceof LoginAware
                ? ((LoginAware) nativeHandle).authStrategy() : null;
    }

    @Override
    public String authTokenRef() {
        LoginInfo login = login();
        return login != null && login.getTokenRef() != null
                ? login.getTokenRef() : defaultTokenRef(url);
    }

    @Override
    public String authExpiresAt() {
        LoginInfo login = login();
        return login == null ? null : login.getExpiresAt();
    }

    @Override
    public boolean isAuthorized() { return nativeHandle != null; }

    @Override
    public MucpSession session() { return session; }

    /** 由 MucpSessionManager 在托管会话时挂载。 */
    public void attachSession(MucpSession session) { this.session = session; }

    @Override
    public Object nativeHandle() { return nativeHandle; }

    @Override
    public List<String> capabilities() { return capability == null ? null : capability.capabilities(); }

    @Override
    public CapabilityInvocation invoke(String capabilityName, Map<String, String> params) throws MucpException {
        ensureOpen();
        if (capability == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "连接未绑定能力层: " + url.getConnectorId());
        }
        long started = System.currentTimeMillis();
        CapabilityInvocation invocation = capability.invoke(this, capabilityName,
                params == null ? Collections.<String, String>emptyMap() : params);
        if (session != null) {
            invocation.setSessionId(session.getSessionId());
        }
        invocation.setConnectorId(capability.id());
        invocation.setElapsedMs(System.currentTimeMillis() - started);
        LOG.info("connector invoke session={} connector={} capability={} success={}",
                session == null ? null : session.getSessionId(), capability.id(), capabilityName,
                invocation.isSuccess());
        return invocation;
    }

    @Override
    public CapabilityInvocation invoke(String capabilityName) throws MucpException {
        return invoke(capabilityName, Collections.<String, String>emptyMap());
    }

    /** 授权态：实时从句柄读，续期后立刻可见；无登录的驱动返回 {@code null}。 */
    private LoginInfo login() {
        return nativeHandle instanceof LoginAware
                ? ((LoginAware) nativeHandle).loginInfo() : null;
    }

    /** 授权凭据引用：只是"哪条会话"的定位符，不含任何令牌原文。 */
    private String defaultTokenRef(MucpUrl url) {
        String system = url.getSystemType() != null ? url.getSystemType()
                : (url.getConnectorId() == null ? "mucp" : url.getConnectorId());
        if (runtime.isMock()) {
            return "tokenref://" + system + "/" + url.getHost();
        }
        return "sessionref://" + system + "/" + url.getHost()
                + (url.getPort() == null ? "" : ":" + url.getPort());
    }

    private void ensureOpen() throws MucpException {
        if (closed.get()) {
            throw new MucpException(MucpErrorCode.MUCP_SESSION_EXPIRED, "连接已关闭");
        }
    }

    @Override
    public boolean isOpen() {
        return !closed.get();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        if (driver != null) {
            driver.close(nativeHandle);
        }
        LOG.info("connector closed id={} connector={} driver={}",
                id, url.getConnectorId(), url.getDriverId());
    }
}
