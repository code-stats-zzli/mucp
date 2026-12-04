package com.omni.framework.mucp.driver;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.connector.Connector;
import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * MUCP 驱动 SPI：与 JDBC 驱动同构，入参只有 {@link MucpUrl} + {@link Credential}。
 *
 * <p>驱动自己从 URL 里取端点、参数与授权方案，不接收上层组装的配置对象。
 * {@link #getConnection} 一步完成「加载依赖 → 建原生句柄（认证）→ 返回活连接」，
 * 连接构造完成即授权成功。</p>
 *
 * <p><b>对外没有单独的授权动作</b>：驱动不暴露认证方法，也不存在"先授权、再建连"或
 * "建完连再授权"的中间态——授权方案是建连的输入，写在 {@link MucpUrl} 上。
 * 但在建连内部，授权是骨架 {@code AbstractDriver} 固定执行的一步（{@code AuthMode}），
 * 驱动只声明"怎么跑"，不自己拼连接。</p>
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

    /** 注入运行时选项、授权策略注册表与本连接器的能力层；由驱动注册表在装配时调用一次。 */
    void bind(com.omni.framework.mucp.RuntimeOptions runtime,
              com.omni.framework.mucp.auth.AuthStrategyRegistry strategies,
              Connector capability);

    /** 加载底层驱动类（Class.forName / 外部 jar），已加载的直接复用。 */
    Class<?> load() throws MucpException;

    /**
     * 建立活连接：建原生句柄（认证在此完成）并返回完整连接。
     *
     * <p>授权方案在建连前已由 URL 确定，连接构造完成即带授权态，调用方无法（也不需要）
     * 再单独授权。</p>
     */
    MucpConnection getConnection(MucpUrl url, Credential credential) throws MucpException;

    /** 幂等关闭原生句柄。 */
    void close(Object nativeHandle);
}
