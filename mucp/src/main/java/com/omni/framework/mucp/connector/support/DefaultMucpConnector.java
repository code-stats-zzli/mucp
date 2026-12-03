package com.omni.framework.mucp.connector.support;

import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.connector.ConnectorSpi;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.url.MucpUrl;
import com.omni.framework.mucp.util.Ids;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** 默认活连接：持原生句柄与授权态，能力执行委托能力 SPI。 */
public class DefaultMucpConnector implements MucpConnector {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultMucpConnector.class);

    private final String id = Ids.requestId().replace("req_", "conn_");
    private final MucpUrl url;
    private final Object nativeHandle;
    private final AuthResult auth;
    private final MucpDriver driver;
    private final ConnectorSpi capability;
    private final ConnectorConfig baseConfig;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private volatile MucpSession session;

    public DefaultMucpConnector(MucpUrl url, Object nativeHandle, AuthResult auth,
                                MucpDriver driver, ConnectorSpi capability, ConnectorConfig baseConfig) {
        this.url = url;
        this.nativeHandle = nativeHandle;
        this.auth = auth;
        this.driver = driver;
        this.capability = capability;
        this.baseConfig = baseConfig;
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
    public AuthResult auth() { return auth; }

    @Override
    public MucpSession session() { return session; }

    /** 由 MucpSessionManager 在注册时挂载会话。 */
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
        CapabilityInvocation invocation = capability.invoke(nativeHandle, url.endpoint(), capabilityName,
                params == null ? Collections.<String, String>emptyMap() : params, dataConfig());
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
     * 数据面配置：基础配置 + 授权态（token / cookie）注入，
     * web 连接器据此组装请求头；凭证原文不进入配置。
     */
    private ConnectorConfig dataConfig() {
        Map<String, String> options = new LinkedHashMap<String, String>();
        if (baseConfig != null) {
            options.putAll(baseConfig.getOptions());
        }
        if (auth != null) {
            put(options, "authScheme", auth.getAuthScheme());
            put(options, "authTokenRef", auth.getTokenRef());
            if ("form-cookie".equalsIgnoreCase(auth.getAuthScheme())
                    || "cookie".equalsIgnoreCase(auth.getAuthScheme())) {
                put(options, "cookie", auth.getTokenRef());
            }
        }
        boolean mock = baseConfig != null && baseConfig.isMock();
        int timeout = baseConfig == null ? 5000 : baseConfig.getTimeoutMs();
        ConnectorConfig config = new ConnectorConfig(mock, timeout, options);
        if (baseConfig != null) {
            config.setAuthStrategy(baseConfig.getAuthStrategy());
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
