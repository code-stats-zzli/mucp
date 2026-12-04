package com.omni.framework.mucp.connector.support;

import com.omni.framework.mucp.RuntimeOptions;
import com.omni.framework.mucp.connector.ConnectorSpi;
import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.message.SystemDescriptor;

import java.util.List;

/** 连接器通用基类：清单加载、能力线索、运行时选项与 mock 探测描述。 */
public abstract class AbstractConnector implements ConnectorSpi {

    /** 连接器自身协议级探测的置信度：端口归属由目录指纹判定，连接器只确认"协议对了"。 */
    public static final int MOCK_CONFIDENCE = 90;

    private final ConnectorManifest manifest;
    private RuntimeOptions runtime = new RuntimeOptions();

    protected AbstractConnector(String manifestId) {
        this.manifest = ManifestLoader.load(manifestId);
    }

    @Override
    public void configure(RuntimeOptions runtime) {
        if (runtime != null) {
            this.runtime = runtime;
        }
    }

    /** 是否全流程模拟。 */
    protected boolean mock() {
        return runtime.isMock();
    }

    /** 连接与探测超时（毫秒）。 */
    protected int timeoutMs() {
        return runtime.getRequestTimeoutMs();
    }

    @Override
    public ConnectorManifest manifest() {
        return manifest;
    }

    @Override
    public List<String> protocols() {
        return manifest.getProtocols();
    }

    @Override
    public List<String> systemTypes() {
        return manifest.getSystemTypes();
    }

    @Override
    public List<String> capabilities() {
        return manifest.getCapabilityHint();
    }

    /** mock 探测结果：不产生任何副作用。 */
    protected SystemDescriptor mockDescriptor(String systemType, String protocol, String banner, int confidence) {
        SystemDescriptor descriptor = new SystemDescriptor(systemType, protocol, id(), confidence);
        descriptor.setBanner(banner);
        descriptor.setNeedsCredential(true);
        descriptor.setCapabilityHint(manifest.getCapabilityHint());
        return descriptor;
    }
}
