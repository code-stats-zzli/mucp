package com.omni.framework.mucp.probe;

import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.SystemDescriptor;
import com.omni.framework.mucp.url.MucpUrl;

/** 协议识别：URL 上已解析出的连接器优先，未指定时逐个探测取置信度最高。 */
public interface ProbeEngine {

    SystemDescriptor probe(MucpUrl url) throws MucpException;
}
