package com.omni.framework.mucp.driver;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.url.MucpUrl;

import java.util.Properties;

/**
 * MUCP 驱动 SPI：只负责"加载底层依赖 + 建原生句柄 + 原生授权"。
 *
 * <p>参数与 JDBC 驱动一致：{@link MucpUrl} + {@link Properties}，驱动自己从里面取需要的项，
 * 不接收上层组装好的配置对象。身份由 {@link com.omni.framework.mucp.catalog.MucpDriverBinding}
 * 写在类上（id 全局唯一 + connector 定义时绑死），没有版本概念。</p>
 *
 * <p>建连与授权分开是为了让策略层能介入授权；两者都由 {@code MucpDriverManager.getConnection}
 * 串起来，上层拿到的已经是授权成功的 {@code MucpConnector}。</p>
 */
public interface MucpDriver {

    /** 驱动 id，与类上 {@link com.omni.framework.mucp.catalog.MucpDriverBinding#id()} 一致。 */
    String id();

    /** 所属连接器 id。 */
    String connectorType();

    /** 配置侧覆盖注入；无覆盖时保留代码侧声明。 */
    void configure(MucpCatalog.Driver spec);

    /** 加载底层驱动类（Class.forName / 外部 jar），已加载的由驱动管理器去重。 */
    Class<?> load() throws MucpException;

    /**
     * 建立原生句柄：数据库直接建 JDBC 连接，Web 建 Cookie 会话，SSH 建 JSch Session。
     * 凭证已由上层解析好，驱动不接触凭证仓库。
     */
    Object connect(MucpUrl url, Properties props, Credential credential) throws MucpException;

    /**
     * 驱动原生授权：未配置授权策略时的兜底逻辑。
     * 已在 {@link #connect} 完成认证的驱动直接返回成功。
     */
    AuthResult authenticate(Object nativeHandle, Credential credential, MucpUrl url) throws MucpException;

    /** 幂等关闭原生句柄。 */
    void close(Object nativeHandle);
}
