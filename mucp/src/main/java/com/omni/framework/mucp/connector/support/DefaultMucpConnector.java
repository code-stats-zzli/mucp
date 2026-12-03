package com.omni.framework.mucp.connector.support;

import com.omni.framework.mucp.connector.ConnectorSpi;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.url.MucpUrl;
import com.omni.framework.mucp.util.Ids;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 默认活连接：原生句柄 + 授权态 + 能力层，都由连接自身持有。
 *
 * <p>没有独立的授权结果对象：授权方案、令牌引用、过期时间就是本类的字段，
 * 由驱动在 {@code getConnection} 内部写入，写入完成即返回给上层。</p>
 */
public class DefaultMucpConnector implements MucpConnector {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultMucpConnector.class);

    private final String id = Ids.requestId().replace("req_", "conn_");
    private final MucpUrl url;
    private final Object nativeHandle;
    private final MucpDriver driver;
    private final ConnectorSpi capability;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    /** 授权态：与连接同生共死，不单独包成结果对象。 */
    private volatile String authScheme;
    private volatile String authTokenRef;
    private volatile String authExpiresAt;

    private volatile MucpSession session;

    public DefaultMucpConnector(MucpUrl url, Object nativeHandle, MucpDriver driver, ConnectorSpi capability) {
        this.url = url;
        this.nativeHandle = nativeHandle;
        this.driver = driver;
        this.capability = capability;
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
    public String authScheme() { return authScheme; }

    @Override
    public String authTokenRef() { return authTokenRef; }

    @Override
    public String authExpiresAt() { return authExpiresAt; }

    @Override
    public boolean isAuthorized() { return authScheme != null; }

    @Override
    public void authorized(String scheme, String tokenRef, String expiresAt) {
        this.authScheme = scheme;
        this.authTokenRef = tokenRef;
        this.authExpiresAt = expiresAt;
    }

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
