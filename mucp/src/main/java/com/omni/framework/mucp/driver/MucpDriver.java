package com.omni.framework.mucp.driver;

import com.omni.framework.mucp.RuntimeConfig;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.connector.Connection;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.Endpoint;

import java.util.List;

/**
 * MUCP 驱动 SPI（类比 JDBC Driver）：抽象的"类加载 + 获取连接 + 授权"三件事。
 *
 * <p>三类基础方法（四类驱动统一流程，只变驱动类名，能力不变）：
 * <ol>
 *   <li>{@link #load()} — Class.forName 加载底层驱动类；</li>
 *   <li>{@link #getConnection(Endpoint, ConnectorConfig)} — 用加载好的类建立原生连接；</li>
 *   <li>{@link #authenticate(Connection, Credential, ConnectorConfig)} — 注入凭证完成授权。</li>
 * </ol>
 *
 * <p>驱动与连接器是两条独立配置线：Driver = 实现类（className + version）通过
 * {@link #connectorType()} 关联一个统一连接器；同一连接器类型下可挂多个驱动
 * （mysql / oracle / postgresql …）。新增驱动实现本接口并登记 ServiceLoader，
 * 或在配置中以 className 反射加载。</p>
 */
public interface MucpDriver {

    /** 驱动逻辑 id（配置侧引用），如 mysql-driver / oracle-driver。 */
    String id();

    /** 关联的连接器类型 id，如 web-connector / database-connector。 */
    String connectorType();

    /** 驱动版本；与 className 共同构成物理身份 className@version。 */
    String version();

    /** 该驱动适用的系统类型（指纹识别结果）。 */
    List<String> systemTypes();

    /** 该驱动适用的协议。 */
    List<String> protocols();

    /**
     * 基础方法一：由注册表加载配置后注入连接参数（className/databaseType/options）。
     * 默认空实现，测试驱动或无外部驱动的子类可不覆盖。
     */
    void configure(RuntimeConfig.DriverConfig config);

    /** 基础方法一（执行）：Class.forName 加载底层驱动类，返回被加载的类。 */
    Class<?> load() throws MucpException;

    /** 基础方法二：建立原生连接。配置不含明文密码，凭证在 authenticate 注入。 */
    Connection getConnection(Endpoint endpoint, ConnectorConfig config) throws MucpException;

    /** 基础方法三：注入凭证并完成授权；不得把凭证原文写入结果或日志。 */
    AuthResult authenticate(Connection connection, Credential credential, ConnectorConfig config) throws MucpException;

    /** 幂等关闭连接及其原生句柄。 */
    void close(Connection connection);
}
