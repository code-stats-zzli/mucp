package com.omni.framework.mucp.connector.support;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.ConnectorSpi;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.MucpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** 默认活连接：委托能力 SPI 执行，授权态从会话注入。 */
public class DefaultMucpConnector implements MucpConnector {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultMucpConnector.class);

    private final MucpConfig config;
    private final Connection nativeConnection;
    private final ConnectorSpi capability;
    private final MucpSession session;
    private final ConnectorConfig connectorConfig;
    private final String driverId;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public DefaultMucpConnector(MucpConfig config, Connection nativeConnection, ConnectorSpi capability,
                                MucpSession session, ConnectorConfig connectorConfig, String driverId) {
        this.config = config;
        this.nativeConnection = nativeConnection;
        this.capability = capability;
        this.session = session;
        this.connectorConfig = connectorConfig;
        this.driverId = driverId;
    }

    @Override
    public MucpSession session() { return session; }

    @Override
    public String id() { return capability == null ? null : capability.id(); }

    @Override
    public String systemType() { return session == null ? null : session.getSystemType(); }

    @Override
    public String connectorType() { return id(); }

    @Override
    public List<String> capabilities() { return capability == null ? null : capability.capabilities(); }

    @Override
    public CapabilityInvocation invoke(String capabilityName, Map<String, String> params) throws MucpException {
        ensureOpen();
        long started = System.currentTimeMillis();
        ConnectorConfig invokeConfig = buildInvokeConfig();
        CapabilityInvocation invocation = capability.invoke(nativeConnection, capabilityName,
                params == null ? Collections.<String, String>emptyMap() : params, invokeConfig);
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

    /**
     * 数据面配置：把会话里的认证态（tokenRef / authToken / cookie）注入给连接器，
     * web 连接器据此组装请求头；凭证原文不写入配置。
     */
    private ConnectorConfig buildInvokeConfig() {
        Map<String, String> options = new LinkedHashMap<String, String>();
        if (connectorConfig != null) {
            options.putAll(connectorConfig.getOptions());
        }
        options.put("driverKey", driverId == null ? "" : driverId);
        if (session != null) {
            put(options, "authTokenRef", session.getAuthTokenRef());
            put(options, "authToken", session.getAuthToken());
            put(options, "cookie", session.getCookie());
            put(options, "authScheme", session.getAuthScheme());
        }
        boolean mock = connectorConfig != null && connectorConfig.isMock();
        int timeout = connectorConfig == null ? 5000 : connectorConfig.getTimeoutMs();
        ConnectorConfig config = new ConnectorConfig(mock, timeout, options);
        if (connectorConfig != null) {
            config.setAuthStrategy(connectorConfig.getAuthStrategy());
        }
        return config;
    }

    private static void put(Map<String, String> options, String key, String value) {
        if (value != null && !value.trim().isEmpty()) {
            options.put(key, value);
        }
    }

    private void ensureOpen() throws MucpException {
        if (closed.get()) {
            throw new MucpException(MucpErrorCode.MUCP_SESSION_EXPIRED, "连接已关闭");
        }
        if (nativeConnection == null || !nativeConnection.isOpen()) {
            throw new MucpException(MucpErrorCode.MUCP_SESSION_EXPIRED, "底层连接已断开");
        }
    }

    @Override
    public Object nativeHandle() {
        return nativeConnection == null ? null : nativeConnection.nativeHandle();
    }

    @Override
    public boolean isOpen() {
        return !closed.get() && nativeConnection != null && nativeConnection.isOpen();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        config.closeConnection(driverId, nativeConnection);
        if (session != null) {
            config.sessionManager().close(session.getSessionId());
        }
        LOG.info("connector closed session={} driver={}",
                session == null ? null : session.getSessionId(), driverId);
    }
}
