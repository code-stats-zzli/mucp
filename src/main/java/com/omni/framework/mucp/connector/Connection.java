package com.omni.framework.mucp.connector;

import com.omni.framework.mucp.message.Endpoint;

/** 连接器建立的原生连接句柄。真实句柄只在连接器内部使用，不暴露给 Agent。 */
public interface Connection {

    String id();

    String connectorId();

    Endpoint endpoint();

    boolean isOpen();

    /** 原生连接对象（JSch Session、JDBC Connection、HttpSession 等），仅连接器内部持有。 */
    Object nativeHandle();
}
