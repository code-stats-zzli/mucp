package com.omni.framework.mucp.connector;

import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityHint;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.SystemDescriptor;

import java.util.List;
import java.util.Map;

/**
 * MUCP Connector SPI：统一能力层。
 *
 * <p>连接器只描述"这一类系统能做什么"（web / database / ssh / mail / queue），
 * 负责系统探测、能力清单和数据面执行；连接建立与授权由 {@code MucpDriver} 负责。
 * 一个连接器类型可以对接任意多个驱动（如 database 对接 mysql / oracle / postgresql）。</p>
 *
 * <p>新增连接器：实现本接口 + 在
 * {@code META-INF/services/com.omni.framework.mucp.connector.MucpConnector}
 * 中登记实现类全名。</p>
 */
public interface MucpConnector {

    /** 连接器类型 id，如 web / database / ssh / mail。 */
    String id();

    List<String> protocols();

    List<String> systemTypes();

    /** 该连接器统一暴露的能力名，如 fetchPage / query / exec / listMessages。 */
    List<String> capabilities();

    /** 无副作用只读探测，带超时。 */
    SystemDescriptor probe(Endpoint endpoint, ConnectorConfig config) throws MucpException;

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

    /** 返回该连接器对应的分发清单（用于完整性校验），允许为 null。 */
    ConnectorManifest manifest();
}
