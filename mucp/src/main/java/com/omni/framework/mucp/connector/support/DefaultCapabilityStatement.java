package com.omni.framework.mucp.connector.support;

import com.omni.framework.mucp.connector.CapabilityStatement;
import com.omni.framework.mucp.connector.Connector;
import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 默认能力语句：持有连接，调用交给能力对象。
 *
 * <p>本类只做两件事：记住"用哪条连接"、拦住"已关闭的语句"。请求本身仍由
 * {@link Connector#invoke} 发出——语句是调用入口，不是协议实现。</p>
 *
 * <p>语句本身不缓存结果、不持有状态机，因此可以按需新建；关闭只影响这一个对象。</p>
 */
public class DefaultCapabilityStatement implements CapabilityStatement {

    private final MucpConnection connection;
    private final Connector connector;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public DefaultCapabilityStatement(MucpConnection connection, Connector connector) {
        this.connection = connection;
        this.connector = connector;
    }

    @Override
    public MucpConnection connection() {
        return connection;
    }

    @Override
    public Connector connector() {
        return connector;
    }

    @Override
    public List<String> capabilities() {
        return connector.capabilities();
    }

    @Override
    public CapabilityInvocation invoke(String capability, Map<String, String> params)
            throws MucpException {
        ensureOpen();
        return connector.invoke(connection, capability,
                params == null ? Collections.<String, String>emptyMap() : params);
    }

    @Override
    public CapabilityInvocation invoke(String capability) throws MucpException {
        return invoke(capability, Collections.<String, String>emptyMap());
    }

    @Override
    public boolean isClosed() {
        return closed.get();
    }

    @Override
    public void close() {
        closed.set(true);
    }

    private void ensureOpen() throws MucpException {
        if (closed.get()) {
            throw new MucpException(MucpErrorCode.MUCP_SESSION_EXPIRED,
                    "语句已关闭，请重新从连接创建: " + connection.id());
        }
    }
}
