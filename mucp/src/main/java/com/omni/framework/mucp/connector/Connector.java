package com.omni.framework.mucp.connector;

import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityHint;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.probe.ProbeVerdict;
import com.omni.framework.mucp.resolver.EndpointFacts;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 连接器能力契约：web / database / ssh / mail 四类统一能力层。
 *
 * <p>与 {@link MucpConnection} 分工对齐 JDBC：{@code Connector} 是"这一类系统能做什么"
 * （对应驱动侧的能力声明），{@code MucpConnection} 是"一条活连接"。</p>
 *
 * <p>只描述能力——探测、能力清单、数据面执行；建连与授权由
 * {@code MucpDriver} 负责。一个能力类型可对接任意多个驱动。</p>
 *
 * <p>探测入参是端点事实而不是 URL：连接器要的是 host/port/业务参数，不是一串待反解的字符串。</p>
 *
 * <p>数据面只收一个 {@link MucpConnection}：端点、参数、原生句柄、授权态都在连接上，
 * 不再拆成多个参数，也没有单独的授权结果对象。</p>
 */
public interface Connector {

    /** 连接器类型 id，如 web / database / ssh / mail。 */
    String id();

    /**
     * 注入运行时选项（mock / 超时）。由注册表在装配时调用一次，
     * 连接器不再从 URL 里翻运行时开关。
     */
    default void configure(com.omni.framework.mucp.RuntimeOptions runtime) {
    }

    List<String> protocols();

    List<String> systemTypes();

    /** 该连接器统一暴露的能力名，如 fetchPage / query / exec / listMessages。 */
    List<String> capabilities();

    /** 无副作用只读探测，带超时；只填确认的字段，没看到就留 null。 */
    ProbeVerdict probe(EndpointFacts facts) throws MucpException;

    /** 能力线索，语义由 MCP Adapter 细化。 */
    CapabilityHint describeCapabilities(Endpoint endpoint) throws MucpException;

    /**
     * 数据面：用已授权连接执行一次具体能力（等价 JDBC {@code Statement.execute*}）。
     *
     * <p>请求由连接器发出，连接只提供原生句柄与授权态；默认拒绝，连接器按需覆盖。</p>
     */
    default CapabilityInvocation invoke(MucpConnection connection, String capability,
                                        Map<String, String> params) throws MucpException {
        throw new MucpException(MucpErrorCode.MUCP_CAPABILITY_NOT_SUPPORTED,
                "连接器 " + id() + " 不支持能力: " + capability);
    }

    /** 无参数能力。 */
    default CapabilityInvocation invoke(MucpConnection connection, String capability)
            throws MucpException {
        return invoke(connection, capability, Collections.<String, String>emptyMap());
    }

    /** 返回该连接器对应的能力清单（用于合法性校验），允许为 null。 */
    ConnectorManifest manifest();
}
