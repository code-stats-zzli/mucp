package com.omni.framework.mucp.connector.support;

import com.omni.framework.mucp.RuntimeOptions;
import com.omni.framework.mucp.auth.AuthRequest;
import com.omni.framework.mucp.connector.Connector;
import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.probe.ProbeVerdict;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 连接器通用基类：清单加载、能力线索、运行时选项与探测结论构造。
 *
 * <p><b>能力调用是固定七步模板</b>（{@link #invoke} 为 final，与驱动骨架对称）：</p>
 * <pre>
 *   invoke                                  ← 唯一入口，子类改不了
 *     ├─ 连接校验 / 能力名校验 / 参数校验
 *     ├─ 过期预续期                          授权步骤，骨架执行
 *     ├─ request(...)                       子类钩子：描述"要发什么"，默认 null
 *     ├─ carryAuth(...)                     授权步骤，骨架执行（值放哪里由策略决定）
 *     ├─ execute(..., request)              子类钩子：发一次请求
 *     ├─ 403 直接失败；401 续期重试一次      授权步骤，骨架执行
 *     └─ 回填 sessionId / connectorId / 耗时 + 审计
 * </pre>
 *
 * <p>新连接器只需实现 {@link #request} 与 {@link #execute} 两个钩子，就自动获得
 * 完整的授权、续期与审计流程；不写 {@code request()} 表示这个域没有可填充的请求
 * （数据库 / SSH / 邮件的认证在原生协议内完成）。</p>
 *
 * <p>连接器仍是共享单例：只看连接、不持有连接，也不会把状态留在实例上。</p>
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
     * 能力调用模板：校验 → 授权 → 执行 → 续期重试 → 回填审计。
     *
     * <p>授权不是某个连接器的私有流程：预续期、请求填充与 401 重试都在这里固定执行。
     * 子类只回答"能力怎么发"，回答不了就返回 null / 抛不支持。</p>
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
        Map<String, String> safeParams = params == null
                ? Collections.<String, String>emptyMap() : params;
        if (!supports(capability)) {
            throw new MucpException(MucpErrorCode.MUCP_CAPABILITY_NOT_SUPPORTED,
                    "连接器 " + id() + " 不支持能力: " + capability);
        }
        String invalid = validate(capability, safeParams);
        if (invalid != null) {
            return CapabilityInvocation.fail(capability, invalid);
        }

        long started = System.currentTimeMillis();
        if (authExpiring(connection) && renew(connection)) {
            LOG.debug("auth renewed before invoke connector={} capability={}", id(), capability);
        }

        AuthRequest request = request(connection, capability, safeParams);
        if (request != null) {
            carryAuth(connection, request);
        }
        CapabilityInvocation result = execute(connection, capability, safeParams, request);
        if (result == null) {
            throw new MucpException(MucpErrorCode.MUCP_CAPABILITY_NOT_SUPPORTED,
                    "连接器 " + id() + " 未返回能力结果: " + capability);
        }
        int rejection = authRejectionStatus(result);
        if (rejection == 403) {
            // 已认证但无权限：续期改变不了授权级别，直接如实失败
            return record(connection, capability, forbidden(capability, result), started);
        }
        if (rejection == 401 && renew(connection)) {
            // 凭证过期：重取授权态、重建请求、只重试一次
            AuthRequest retry = request(connection, capability, safeParams);
            if (retry != null) {
                carryAuth(connection, retry);
            }
            CapabilityInvocation again = execute(connection, capability, safeParams, retry);
            if (again != null) {
                result = authRejectionStatus(again) == 401
                        ? authFailed(capability, again) : again;
            }
        }
        return record(connection, capability, result, started);
    }

    /** 能力名合法性：以清单为准；清单没声明时向后兼容、交由子类拒绝。 */
    protected boolean supports(String capability) {
        if (capability == null) {
            return false;
        }
        ConnectorManifest m = manifest();
        List<String> hints = m == null ? null : m.getCapabilityHint();
        return hints == null || hints.isEmpty() || hints.contains(capability);
    }

    /** 参数校验：返回错误信息表示失败，null 表示通过。子类按需覆写。 */
    protected String validate(String capability, Map<String, String> params) {
        return null;
    }

    /**
     * 描述本次调用要发的请求；默认 null 表示这个域没有可填充的请求对象。
     *
     * <p>这里只放 method / target / 会话 Cookie 这类"请求骨架"；授权值由骨架的
     * {@link #carryAuth} 写入，子类不认识方案也不接触 token。</p>
     */
    protected AuthRequest request(MucpConnection connection, String capability,
                                  Map<String, String> params) throws MucpException {
        return null;
    }

    /** 执行钩子：用连接上的原生句柄发一次请求，不持有连接。 */
    protected CapabilityInvocation execute(MucpConnection connection, String capability,
                                           Map<String, String> params,
                                           AuthRequest request) throws MucpException {
        return execute(connection, capability, params);
    }

    /** 旧三参数钩子：保留兼容，新连接器请覆写四参数版本。 */
    protected CapabilityInvocation execute(MucpConnection connection, String capability,
                                           Map<String, String> params) throws MucpException {
        throw new MucpException(MucpErrorCode.MUCP_CAPABILITY_NOT_SUPPORTED,
                "连接器 " + id() + " 不支持能力: " + capability);
    }

    /**
     * 请求被服务端拒绝：只有 401 代表凭证过期、值得续期。
     *
     * <p>403 是"已认证但无权限"，续期再多次也不会变；它由骨架直接转成明确失败，
     * 不会再调用 {@link #renew}。Override 本方法可自定义拒绝判定，但骨架仍以
     * status 区分 401 / 403 两条路径。</p>
     */
    protected boolean authRejected(CapabilityInvocation result) {
        return authRejectionStatus(result) == 401;
    }

    /** 从结果数据里读出 401 / 403；其他值一律 0（不是授权拒绝）。 */
    private static int authRejectionStatus(CapabilityInvocation result) {
        Object data = result == null ? null : result.getData();
        if (!(data instanceof Map)) {
            return 0;
        }
        Object status = ((Map<?, ?>) data).get("status");
        if (!(status instanceof Number)) {
            return 0;
        }
        int code = ((Number) status).intValue();
        return code == 401 || code == 403 ? code : 0;
    }

    /** 403 直接失败，保留原始 data 供排障，但不再标成功。 */
    private static CapabilityInvocation forbidden(String capability, CapabilityInvocation source) {
        CapabilityInvocation failure = CapabilityInvocation.fail(capability,
                MucpErrorCode.MUCP_AUTH_FAILED.name() + ": 权限不足 (HTTP 403)，续期不会改变授权级别");
        failure.setData(source.getData());
        return failure;
    }

    /** 续期后仍 401：明确失败并留下两次状态，不静默拿第二次结果当成功。 */
    private static CapabilityInvocation authFailed(String capability, CapabilityInvocation second) {
        CapabilityInvocation failure = CapabilityInvocation.fail(capability,
                MucpErrorCode.MUCP_AUTH_FAILED.name()
                        + ": 续期后仍被拒绝 (first=401, second=401)");
        failure.setData(second.getData());
        return failure;
    }

    /** 请求前发现授权已过期：先续一次，避免打一次注定失败的请求。 */
    protected boolean authExpiring(MucpConnection connection) {
        com.omni.framework.mucp.auth.SecurityContext auth = connection.auth();
        if (!auth.renewable()) {
            return false;
        }
        com.omni.framework.mucp.auth.AuthState state = auth.state();
        return state != null && state.present() && state.expired();
    }

    /**
     * 续期：调授权上下文的完整闭环，任何连接器都可用。
     *
     * <p>没有策略（原生内认证 / mock）时是空操作，返回 false；
     * 失败只记录并返回 false，由调用方决定继续用旧授权还是如实返回失败。</p>
     */
    protected boolean renew(MucpConnection connection) {
        com.omni.framework.mucp.auth.SecurityContext auth = connection.auth();
        if (!auth.renewable()) {
            return false;
        }
        try {
            com.omni.framework.mucp.auth.AuthState next = auth.renew();
            boolean success = next != null && next.present();
            LOG.info("auth renewed connector={} endpoint={} success={} expiresAt={}",
                    id(), connection.url().endpoint(), success,
                    next == null ? null : next.expiresAtIso());
            return success;
        } catch (MucpException e) {
            LOG.warn("auth renew failed connector={} endpoint={} code={}",
                    id(), connection.url().endpoint(), e.getCode());
            return false;
        }
    }

    /** 回填元信息与审计：骨架独占，子类无法跳过。 */
    private CapabilityInvocation record(MucpConnection connection, String capability,
                                        CapabilityInvocation invocation, long started) {
        String sessionId = connection.sessionId();
        if (sessionId != null) {
            invocation.setSessionId(sessionId);
        }
        invocation.setConnectorId(id());
        invocation.setElapsedMs(System.currentTimeMillis() - started);
        LOG.info("capability invoke session={} connector={} capability={} success={}",
                sessionId, id(), capability, invocation.isSuccess());
        return invocation;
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
