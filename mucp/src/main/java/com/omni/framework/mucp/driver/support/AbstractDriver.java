package com.omni.framework.mucp.driver.support;

import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.support.ManagedConnection;
import com.omni.framework.mucp.driver.MucpDriver;

/** 驱动通用基类：统一幂等关闭语义，子类只需释放原生句柄。 */
public abstract class AbstractDriver implements MucpDriver {

    protected AbstractDriver() {
    }

    @Override
    public void close(Connection connection) {
        if (!(connection instanceof ManagedConnection)) {
            return;
        }
        ManagedConnection managed = (ManagedConnection) connection;
        if (!managed.isOpen()) {
            return;
        }
        try {
            closeNative(managed.detachNativeHandle());
        } finally {
            managed.markClosed();
        }
    }

    /** 释放驱动创建的原生资源；无原生资源时留空。 */
    protected abstract void closeNative(Object handle);
}
