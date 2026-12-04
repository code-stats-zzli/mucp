package com.omni.framework.mucp.connector.support;

import com.omni.framework.mucp.RuntimeOptions;
import com.omni.framework.mucp.auth.login.LoginAware;
import com.omni.framework.mucp.auth.login.LoginInfo;
import com.omni.framework.mucp.auth.strategy.AuthStrategy;
import com.omni.framework.mucp.connector.CapabilityStatement;
import com.omni.framework.mucp.connector.Connector;
import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.probe.ProbeReport;
import com.omni.framework.mucp.probe.ProbeVerdict;
import com.omni.framework.mucp.url.MucpUrl;
import com.omni.framework.mucp.util.Ids;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 默认活连接：只持有原生句柄与授权态，不执行能力。
 *
 * <p>能力调用不在本类：{@link #statement()} 交出绑定本连接的能力语句，请求由它发。
 * 本类因此只有三类方法——读元信息、读授权态、关闭。</p>
 *
 * <p>授权态不在这里复制一份：它活在原生句柄里（如 {@code WebSession}），本类只读。
 * 这样续期（401 重登、令牌刷新）只更新句柄，连接对象无需"重新授权"，
 * 也不会出现两个地方各存一份 token 而不一致。</p>
 *
 * <p>探测结论同样不另存：它已经写进 URL（{@link ProbeReport}），
 * {@link #system()} 按需还原，驱动与连接器看到的是同一份。</p>
 */
public class DefaultConnection implements MucpConnection {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultConnection.class);

    private final String id = Ids.requestId().replace("req_", "conn_");
    private final MucpUrl url;
    private final Object nativeHandle;
    private final MucpDriver driver;
    private final Connector connector;
    private final RuntimeOptions runtime;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private volatile MucpSession session;

    public DefaultConnection(MucpUrl url, Object nativeHandle, MucpDriver driver,
                             Connector connector, RuntimeOptions runtime) {
        this.url = url;
        this.nativeHandle = nativeHandle;
        this.driver = driver;
        this.connector = connector;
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
    public ProbeVerdict system() { return ProbeReport.read(url); }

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
    public CapabilityStatement statement() {
        if (connector == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "连接未绑定能力对象: " + url.getConnectorId());
        }
        return new DefaultCapabilityStatement(this, connector);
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
        LOG.info("connection closed id={} connector={} driver={}",
                id, url.getConnectorId(), url.getDriverId());
    }
}
