package com.omni.framework.mucp;

import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.ConnectRequest;
import com.omni.framework.mucp.message.MucpSession;

/** MUCP Runtime 门面：Connect → Probe → Resolve → Auth → Session → Handoff。 */
public interface MucpRuntime {

    /** 默认工厂：Java 8 接口静态方法，避免调用方依赖实现类。 */
    static MucpRuntime create(RuntimeConfig config) {
        return new DefaultMucpRuntime(config);
    }

    MucpResult connect(ConnectRequest request) throws MucpException;

    MucpSession getSession(String sessionId) throws MucpException;

    void close(String sessionId);

    void closeAll();
}
