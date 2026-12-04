package com.omni.framework.mucp.connector.support;

import com.omni.framework.mucp.RuntimeOptions;
import com.omni.framework.mucp.connector.ConnectorSpi;
import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.probe.ProbeVerdict;

import java.util.List;

/** 连接器通用基类：清单加载、能力线索、运行时选项与探测结论构造。 */
public abstract class AbstractConnector implements ConnectorSpi {

    /** 连接器自身协议级探测的置信度：端口归属由目录指纹判定，连接器只确认"协议对了"。 */
    public static final int SELF_CONFIDENCE = 90;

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

    /** 连接器自述结论：只填它真的确认的字段，能力线索来自清单。 */
    protected ProbeVerdict verdict(String systemKey, String protocol, String evidence, int confidence) {
        ProbeVerdict verdict = new ProbeVerdict(id(), id(), systemKey, protocol, confidence);
        verdict.setEvidence(evidence);
        verdict.setNeedsCredential(true);
        for (String capability : manifest.getCapabilityHint()) {
            verdict.capability(capability);
        }
        return verdict;
    }
}
