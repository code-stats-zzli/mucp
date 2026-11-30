package com.omni.framework.mucp.connector.support;

import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.util.Ids;

/** 通用连接句柄实现，close 幂等。 */
public class ManagedConnection implements Connection {

    private final String id = Ids.requestId().replace("req_", "conn_");
    private final String connectorId;
    private final Endpoint endpoint;
    private volatile Object nativeHandle;
    private volatile boolean open = true;

    public ManagedConnection(String connectorId, Endpoint endpoint, Object nativeHandle) {
        this.connectorId = connectorId;
        this.endpoint = endpoint;
        this.nativeHandle = nativeHandle;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String connectorId() {
        return connectorId;
    }

    @Override
    public Endpoint endpoint() {
        return endpoint;
    }

    @Override
    public boolean isOpen() {
        return open;
    }

    @Override
    public Object nativeHandle() {
        return nativeHandle;
    }

    /** 幂等关闭。 */
    public void markClosed() {
        this.open = false;
    }

    /** 认证阶段到位后替换原生句柄（例如 JDBC 连接建立于 authenticate 阶段）。 */
    public void setNativeHandle(Object nativeHandle) {
        this.nativeHandle = nativeHandle;
    }

    /** 供连接器释放原生资源，不覆盖幂等状态。 */
    public Object detachNativeHandle() {
        return nativeHandle;
    }
}
