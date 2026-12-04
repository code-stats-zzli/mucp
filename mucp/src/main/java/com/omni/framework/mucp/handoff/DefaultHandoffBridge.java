package com.omni.framework.mucp.handoff;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityHandoff;
import com.omni.framework.mucp.message.CapabilityHint;
import com.omni.framework.mucp.message.MucpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;

/** 默认移交网桥：能力入口绑定到会话，防止越权读取。 */
public class DefaultHandoffBridge implements HandoffBridge {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultHandoffBridge.class);

    private final MucpConfig config;

    public DefaultHandoffBridge(MucpConfig config) {
        this.config = config;
    }

    @Override
    public CapabilityHandoff handoff(MucpSession session, CapabilityHint hint) throws MucpException {
        if (session == null || session.isExpired()) {
            throw new MucpException(MucpErrorCode.MUCP_SESSION_EXPIRED,
                    "会话不存在或已过期，拒绝能力移交");
        }
        if (hint == null) {
            throw new MucpException(MucpErrorCode.MUCP_CAPABILITY_HANDOFF_FAILED,
                    "能力线索为空，无法移交");
        }
        String mcpServer = config.runtime().getMcpServer().replaceAll("/+$", "") + "/" + session.getSessionId();
        CapabilityHandoff handoff = new CapabilityHandoff(
                session.getSessionId(),
                session.getCapabilitiesEndpoint(),
                mcpServer,
                hint.getCapabilities() == null ? new ArrayList<String>() : hint.getCapabilities());
        LOG.info("capability handed off sessionId={} mcpServer={} capabilities={}",
                session.getSessionId(), mcpServer, handoff.getCapabilities().size());
        return handoff;
    }
}
