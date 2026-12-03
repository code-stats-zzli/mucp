package com.omni.framework.mucp.driver;

import com.omni.framework.mucp.auth.AuthBroker;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.connector.ConnectorSpi;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * MUCP 驱动 SPI：与 JDBC 驱动同构，入参只有 {@link MucpUrl} + {@link Credential}。
 *
 * <p>驱动自己从 URL 里取端点、参数与授权方案，不接收上层组装的配置对象。
 * {@link #getConnection} 一步完成「加载依赖 → 建原生句柄 → 授权 → 返回活连接」，
 * 上层拿到 {@link MucpConnector} 就代表已经授权成功。</p>
 *
 * <p><b>授权不是独立步骤</b>：驱动不对外暴露任何认证方法，认证只在 {@link #getConnection}
 * 内部发生；外部拿不到"先授权、再建连"这种半成品中间态。</p>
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

    /** 注入授权策略执行器与本连接器的能力层；由驱动注册表在装配时调用一次。 */
    void bind(AuthBroker authBroker, ConnectorSpi capability);

    /** 加载底层驱动类（Class.forName / 外部 jar），已加载的直接复用。 */
    Class<?> load() throws MucpException;

    /**
     * 建立活连接，也是唯一的授权入口：建原生句柄 → 写入授权态 → 返回完整连接。
     *
     * <p>没有两次返回、没有授权结果对象：授权方案与令牌引用就是连接的字段，
     * 方法返回时连接已完整，调用方无法（也不需要）再单独授权。</p>
     */
    MucpConnector getConnection(MucpUrl url, Credential credential) throws MucpException;

    /** 幂等关闭原生句柄。 */
    void close(Object nativeHandle);
}
