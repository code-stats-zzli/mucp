package com.omni.framework.mucp.probe;

import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.message.SystemDescriptor;

/** 协议识别：端口指纹 / Banner / 连接器 probe / 人工指定。 */
public interface ProbeEngine {

    SystemDescriptor probe(Endpoint endpoint, String preferredConnector, ConnectorConfig config) throws MucpException;
}
