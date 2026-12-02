package com.omni.framework.mucp.driver;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.Endpoint;

/**
 * MUCP 驱动 SPI：负责"类加载 + 取连接 + 授权"，不负责能力调用。
 *
 * <p>身份由 {@link com.omni.framework.mucp.catalog.MucpDriverBinding} 写在类上
 * （id 全局唯一 + connector 定义时绑死），没有版本概念；一个连接器下可挂多个驱动，
 * 但只有一个是默认，端点显式指定另一个时必须属于同一连接器。</p>
 */
public interface MucpDriver {

    /** 驱动 id，与类上 {@link com.omni.framework.mucp.catalog.MucpDriverBinding#id()} 一致。 */
    String id();

    /** 所属连接器 id。 */
    String connectorType();

    /** 配置侧覆盖注入；无覆盖时保留代码侧声明。 */
    void configure(MucpCatalog.Driver spec);

    /** 基础方法一：Class.forName 加载底层驱动类。 */
    Class<?> load() throws MucpException;

    /** 基础方法二：建立原生连接；配置不含明文密码。 */
    Connection getConnection(Endpoint endpoint, ConnectorConfig config) throws MucpException;

    /** 基础方法三：注入凭证完成授权；不得把凭证原文写入结果或日志。 */
    AuthResult authenticate(Connection connection, Credential credential, ConnectorConfig config) throws MucpException;

    /** 幂等关闭连接及其原生句柄。 */
    void close(Connection connection);
}
