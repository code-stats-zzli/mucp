package com.omni.framework.mucp.driver;

import com.omni.framework.mucp.auth.AuthBroker;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.connector.ConnectorSpi;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * MUCP 驱动 SPI：与 JDBC 驱动同构，入参只有 {@link MucpUrl} + {@link Credential}。
 *
 * <p>驱动自己从 URL 里取端点、参数与授权方案，不接收上层组装的配置对象。
 * {@link #getConnection} 一步完成「加载依赖 → 建原生句柄 → 授权 → 返回活连接」，
 * 上层拿到 {@link MucpConnector} 就代表已经授权成功。</p>
 *
 * <p>身份由 {@link com.omni.framework.mucp.catalog.MucpDriverBinding} 写在类上
 * （id 全局唯一 + connector 定义时绑死），没有版本概念。</p>
 */
public interface MucpDriver {

    /** 驱动 id，与类上 {@link com.omni.framework.mucp.catalog.MucpDriverBinding#id()} 一致。 */
    String id();

    /** 所属连接器 id。 */
    String connectorType();

    /** 配置侧覆盖注入；无覆盖时保留代码侧声明。 */
    void configure(MucpCatalog.Driver spec);

    /** 注入授权代理与本连接器的能力层；由驱动注册表在装配时调用一次。 */
    void bind(AuthBroker authBroker, ConnectorSpi capability);

    /** 加载底层驱动类（Class.forName / 外部 jar），已加载的直接复用。 */
    Class<?> load() throws MucpException;

    /**
     * 建立活连接：建原生句柄 → 授权 → 组装 {@link MucpConnector}。
     * 返回即意味着认证成功，调用方无需再单独授权。
     */
    MucpConnector getConnection(MucpUrl url, Credential credential) throws MucpException;

    /**
     * 驱动原生授权（未指定授权策略时的兜底）。
     * 已在建连时完成认证的驱动直接返回成功。
     */
    AuthResult authenticate(Object nativeHandle, Credential credential, MucpUrl url) throws MucpException;

    /** 幂等关闭原生句柄。 */
    void close(Object nativeHandle);
}
