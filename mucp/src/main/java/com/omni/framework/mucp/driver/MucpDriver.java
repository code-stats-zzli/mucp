package com.omni.framework.mucp.driver;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.Endpoint;

import java.util.List;

/**
 * MUCP 驱动 SPI（类比 JDBC Driver）：负责"建立连接 + 执行授权"。
 *
 * <p>驱动与连接器是两条独立配置线：
 * <ul>
 *   <li>Driver = 实现类（className + version），通过 {@link #connectorType()} 关联到一个连接器类型；
 *       同一个连接器类型（如 database）下可以挂多个驱动（mysql / oracle / postgresql …）。</li>
 *   <li>Connector = 统一能力层（web / database / ssh / mail），只定义和执行能力，不关心底层驱动。</li>
 * </ul>
 * 新增驱动只需实现本接口并登记到 ServiceLoader，或在配置中以 className 反射加载。</p>
 */
public interface MucpDriver {

    /** 驱动逻辑 id（配置侧引用），如 mysql-driver / oracle-driver。 */
    String id();

    /** 关联的连接器类型 id，如 web / database / ssh / mail。 */
    String connectorType();

    /** 驱动版本；与 className 共同构成物理身份 className@version。 */
    String version();

    /** 该驱动适用的系统类型（指纹识别结果），如 mysql / postgresql / oracle。 */
    List<String> systemTypes();

    /** 该驱动适用的协议。 */
    List<String> protocols();

    /** 建立原生连接；配置不含明文密码。驱动负责释放该连接。 */
    Connection connect(Endpoint endpoint, ConnectorConfig config) throws MucpException;

    /** 注入凭证并完成授权；不得把凭证原文写入结果或日志。 */
    AuthResult authenticate(Connection connection, Credential credential, ConnectorConfig config) throws MucpException;

    /** 幂等关闭连接及其原生句柄。 */
    void close(Connection connection);
}
