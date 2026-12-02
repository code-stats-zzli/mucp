package com.omni.framework.mucp.connector;

import com.omni.framework.mucp.message.Endpoint;

/** 连接句柄：由驱动建立并托管，真实句柄只在连接器内部使用，不暴露给 Agent。 */
public interface Connection {

    String id();

    /** 建立该连接的驱动物理身份 className@version。 */
    String driverKey();

    /** 该连接归属的连接器类型 id（如 web-connector / database-connector）。 */
    String connectorType();

    /** 兼容旧语义：返回 connectorType。 */
    String connectorId();

    Endpoint endpoint();

    boolean isOpen();

    /** 原生连接对象（JSch Session、JDBC Connection、CookieManager 等），仅内部持有。 */
    Object nativeHandle();
}
