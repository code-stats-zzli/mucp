package com.omni.framework.mucp.connector;

import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.message.CapabilityHint;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.SystemDescriptor;
import com.omni.framework.mucp.url.MucpUrl;

import java.util.List;
import java.util.Map;

/**
 * 连接器能力 SPI（内部扩展点）：web / database / ssh / mail 四类统一能力层。
 *
 * <p>只描述"这一类系统能做什么"——探测、能力清单、数据面执行；建连与授权由
 * {@code MucpDriver} 负责。一个能力类型可对接任意多个驱动。</p>
 *
 * <p>数据面入参与驱动一致：{@link MucpUrl} 承载端点与参数，{@link AuthResult} 承载授权态，
 * 原生句柄由驱动建好后透传进来；不额外引入配置对象。</p>
 */
public interface ConnectorSpi {

    /** 连接器类型 id，如 web / database / ssh / mail。 */
    String id();

    List<String> protocols();

    List<String> systemTypes();

    /** 该连接器统一暴露的能力名，如 fetchPage / query / exec / listMessages。 */
    List<String> capabilities();

    /** 无副作用只读探测，带超时。 */
    SystemDescriptor probe(MucpUrl url) throws MucpException;

    /** 能力线索，语义由 MCP Adapter 细化。 */
    CapabilityHint describeCapabilities(Endpoint endpoint) throws MucpException;

    /** 数据面：用已授权连接的原生句柄执行一次具体能力。默认拒绝，连接器按需覆盖。 */
    default CapabilityInvocation invoke(Object nativeHandle, MucpUrl url, AuthResult auth,
                                        String capability, Map<String, String> params) throws MucpException {
        throw new MucpException(MucpErrorCode.MUCP_CAPABILITY_NOT_SUPPORTED,
                "连接器 " + id() + " 不支持能力: " + capability);
    }

    /** 返回该连接器对应的能力清单（用于合法性校验），允许为 null。 */
    ConnectorManifest manifest();
}
