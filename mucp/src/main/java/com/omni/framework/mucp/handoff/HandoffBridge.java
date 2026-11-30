package com.omni.framework.mucp.handoff;

import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityHandoff;
import com.omni.framework.mucp.message.CapabilityHint;
import com.omni.framework.mucp.message.MucpSession;

/** 把已认证会话的能力入口移交 MCP Adapter。 */
public interface HandoffBridge {

    CapabilityHandoff handoff(MucpSession session, CapabilityHint hint) throws MucpException;
}
