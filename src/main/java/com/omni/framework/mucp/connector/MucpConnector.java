package com.omni.framework.mucp.connector;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.CapabilityHint;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.SystemDescriptor;

import java.util.List;
import java.util.Map;

/**
 * MUCP Connector SPI（docs/connector-interface.md）。
 *
 * <p>新增连接器只需：实现本接口 + 在
 * {@code META-INF/services/com.omni.framework.mucp.connector.MucpConnector}
 * 中登记实现类全名，ServiceLoader 即会发现它——即"类路线新增"。</p>
 */
public interface MucpConnector {

    String id();

    List<String> protocols();

    List<String> systemTypes();

    /** 无副作用只读探测，带超时。 */
    SystemDescriptor probe(Endpoint endpoint, ConnectorConfig config) throws MucpException;

    /** 使用原生协议建立连接，配置不含明文密码。 */
    Connection connect(Endpoint endpoint, ConnectorConfig config) throws MucpException;

    /** 凭证由 Runtime 注入，连接器不得回传凭证原文。 */
    AuthResult authenticate(Connection connection, Credential credential, ConnectorConfig config) throws MucpException;

    /** 能力线索，语义由 MCP Adapter 细化。 */
    CapabilityHint describeCapabilities(Connection connection) throws MucpException;

    /**
     * 数据面：用已认证连接执行一次具体能力。
     * 默认拒绝，连接器按需覆盖；params 由调用方提供，不得包含凭证原文。
     */
    default CapabilityInvocation invoke(Connection connection, String capability,
                                        Map<String, String> params, ConnectorConfig config) throws MucpException {
        throw new MucpException(MucpErrorCode.MUCP_CAPABILITY_NOT_SUPPORTED,
                "连接器 " + id() + " 不支持能力: " + capability);
    }

    /** 幂等关闭。 */
    void close(Connection connection);

    /** 返回该连接器对应的 manifest（用于完整性校验）。 */
    ConnectorManifest manifest();
}
