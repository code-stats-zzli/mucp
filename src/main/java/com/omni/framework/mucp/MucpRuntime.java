package com.omni.framework.mucp;

import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.ConnectRequest;
import com.omni.framework.mucp.message.MucpSession;

import java.util.Map;

/** MUCP Runtime 门面：Connect → Probe → Resolve → Auth → Session → Handoff。 */
public interface MucpRuntime {

    /** 默认工厂：Java 8 接口静态方法，避免调用方依赖实现类。 */
    static MucpRuntime create(RuntimeConfig config) {
        return new DefaultMucpRuntime(config);
    }

    MucpResult connect(ConnectRequest request) throws MucpException;

    MucpSession getSession(String sessionId) throws MucpException;

    /**
     * 用已认证会话执行一个能力（数据面）。会话必须有效且未关闭。
     *
     * @param sessionId connect 返回的会话 ID
     * @param capability 连接器 manifest 中声明的能力名，如 fetchPage / query / exec
     * @param params 能力参数，如 url / sql / command；不得传凭证原文
     */
    CapabilityInvocation invoke(String sessionId, String capability,
                                Map<String, String> params) throws MucpException;

    /** 便捷方法：无参数调用能力。 */
    default CapabilityInvocation invoke(String sessionId, String capability) throws MucpException {
        return invoke(sessionId, capability, java.util.Collections.<String, String>emptyMap());
    }

    void close(String sessionId);

    void closeAll();
}
