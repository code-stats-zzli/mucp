package com.omni.framework.mucp.connector.support;

import com.omni.framework.mucp.RuntimeOptions;
import com.omni.framework.mucp.auth.AuthRequest;
import com.omni.framework.mucp.connector.Connector;
import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.probe.ProbeVerdict;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 连接器通用基类：清单加载、能力线索、运行时选项与探测结论构造。
 *
 * <p>能力调用是模板方法：{@link #invoke} 固定做前置校验、计时、审计与回填，
 * 子类只实现 {@link #execute} 这一件事——"这个能力到底怎么发"。子类改不了
 * 调用契约（不记审计、不填 sessionId 都不行），也拿不到跨连接的状态。</p>
 */
public abstract class AbstractConnector implements Connector {

    private static final Logger LOG = LoggerFactory.getLogger(AbstractConnector.class);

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

    /**
     * 把授权写进请求：任何连接器一行完成，不需要认识方案。
     *
     * <p>值放哪里由连接的授权上下文决定（默认按方案查表，自定义携带方式来自策略）；
     * 数据库 / SSH / 邮件这类没有请求头的域是空操作，不用特判。</p>
     */
    protected final void carryAuth(MucpConnection connection, AuthRequest request) throws MucpException {
        if (connection == null || request == null) {
            return;
        }
        connection.auth().carry(request);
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

    /**
     * 能力调用模板：前置校验 → 子类执行 → 回填元信息 → 审计。
     *
     * <p>前置校验只有一个：连接必须是打开的。能力名合法性、参数、协议细节都由
     * {@link #execute} 自己判断——不同连接器的"不支持"语义不一样。</p>
     */
    @Override
    public final CapabilityInvocation invoke(MucpConnection connection, String capability,
                                             Map<String, String> params) throws MucpException {
        if (connection == null) {
            throw new MucpException(MucpErrorCode.MUCP_SESSION_EXPIRED, "能力调用缺少连接");
        }
        if (!connection.isOpen()) {
            throw new MucpException(MucpErrorCode.MUCP_SESSION_EXPIRED, "连接已关闭");
        }
        long started = System.currentTimeMillis();
        CapabilityInvocation invocation = execute(connection, capability,
                params == null ? Collections.<String, String>emptyMap() : params);
        if (invocation == null) {
            throw new MucpException(MucpErrorCode.MUCP_CAPABILITY_NOT_SUPPORTED,
                    "连接器 " + id() + " 未返回能力结果: " + capability);
        }
        MucpSession session = connection.session();
        if (session != null) {
            invocation.setSessionId(session.getSessionId());
        }
        invocation.setConnectorId(id());
        invocation.setElapsedMs(System.currentTimeMillis() - started);
        LOG.info("capability invoke session={} connector={} capability={} success={}",
                session == null ? null : session.getSessionId(), id(), capability,
                invocation.isSuccess());
        return invocation;
    }

    /**
     * 子类唯一的执行钩子：用连接上的原生句柄发一次请求。
     *
     * <p>只看连接、不持有连接——连接器是共享单例，持有连接会把实例变成会话级对象，
     * 也会让并发调用互相污染。</p>
     */
    protected CapabilityInvocation execute(MucpConnection connection, String capability,
                                           Map<String, String> params) throws MucpException {
        throw new MucpException(MucpErrorCode.MUCP_CAPABILITY_NOT_SUPPORTED,
                "连接器 " + id() + " 不支持能力: " + capability);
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
