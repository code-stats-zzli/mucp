package com.omni.framework.mucp.builder;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.driver.DriverDescriptor;
import com.omni.framework.mucp.driver.MucpDriverManager;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.SystemDescriptor;
import com.omni.framework.mucp.probe.ProbeReport;
import com.omni.framework.mucp.probe.ProbeRequest;
import com.omni.framework.mucp.resolver.EndpointResolver;
import com.omni.framework.mucp.resolver.IntegrityVerifier;
import com.omni.framework.mucp.resolver.ResolvedEndpoint;
import com.omni.framework.mucp.url.MucpUrl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.Properties;

/**
 * 内部编排器：把"URL → 活连接"拆成六步模板，会话不在本类职责内。
 *
 * <pre>
 *   1 PARSE    解析 URL（裸端点 / mucp: 协议 URL），只描述用户写了什么
 *   2 RESOLVE  目录匹配：端口指纹 + 显式提示 + 上层覆盖 → connector / system / driver / 端口
 *   3 PROBE    探测器确认系统与协议，结论写回 URL（可修正 RESOLVE 的判定）
 *   4 VERIFY   驱动描述符签名校验
 *   5 LOAD     加载真实依赖（类路径 / 下载 / 自定义），类名回写 URL 供驱动复用
 *   6 CONNECT  MucpDriverManager.getConnection(url) —— 建连（含登录）后返回完整连接
 * </pre>
 *
 * <p>已解析的端点走 {@link #build(ResolvedEndpoint)}：跳过 PARSE/RESOLVE，
 * 因为 {@link ResolvedEndpoint#toUrl()} 已经把字段一次性带全，不必再"解析结果 → 配置对象 → URL"
 * 反复搬运。</p>
 *
 * <p>PROBE 不是"打个日志"的步骤：它决定后续驱动、参数与能力是否对得上，
 * 结论（系统、协议、版本、证据、能力线索）通过 {@link ProbeReport} 写进 URL，
 * 驱动与连接器都能读到。RESOLVE 只给候选，PROBE 才是最终判定；用户显式指定的
 * 连接器不会被探测覆盖。</p>
 *
 * <p>没有独立的"授权"步骤：授权方案是建连的输入（URL 上的策略），
 * 连接构造完成即带授权态。上层拿不到"已连接未授权"的中间态。</p>
 */
public class MucpConnectorBuilder {

    private static final Logger LOG = LoggerFactory.getLogger(MucpConnectorBuilder.class);

    /** 探测结论达到该置信度才允许改判 RESOLVE 的连接器/型号归属。 */
    private static final int ADOPT_CONFIDENCE = 70;

    private final MucpConfig config;
    private final MucpDriverManager driverManager;

    public MucpConnectorBuilder(MucpConfig config) {
        this(config, new MucpDriverManager(config));
    }

    public MucpConnectorBuilder(MucpConfig config, MucpDriverManager driverManager) {
        this.config = config;
        this.driverManager = driverManager;
    }

    /** 六步模板：URL + props → 完整活连接。 */
    public MucpConnector build(String url, Properties props) throws MucpException {
        MucpUrl parsed = MucpUrl.parse(url);                                     // 1 PARSE
        ResolvedEndpoint resolved = EndpointResolver.resolve("adhoc", parsed,    // 2 RESOLVE
                props, config.getCatalog());
        return build(resolved);
    }

    /**
     * 从已解析端点建连：跳过 PARSE/RESOLVE，直接 PROBE → VERIFY → LOAD → CONNECT。
     *
     * <p>上层拿到 {@link ResolvedEndpoint} 后不必再拼 URL 与 props，
     * 一条 {@link ResolvedEndpoint#toUrl()} 就是唯一转换。</p>
     */
    public MucpConnector build(ResolvedEndpoint resolved) throws MucpException {
        long started = System.currentTimeMillis();

        MucpUrl probed = probe(resolved.toUrl(), resolved);                     // 3 PROBE
        DriverDescriptor driver = verify(probed);                               // 4 VERIFY
        Class<?> driverClass = driverManager.load(driver);                      // 5 LOAD
        MucpConnector connector = driverManager.getConnection(reuse(probed, driverClass)); // 6 CONNECT

        SystemDescriptor system = ProbeReport.read(probed);
        LOG.info("connector built system={} protocol={} connector={} driver={} confidence={} elapsedMs={}",
                probed.getSystemType(), system == null ? null : system.getProtocol(),
                probed.getConnectorId(), driver.getId(),
                system == null ? null : system.getConfidence(),
                System.currentTimeMillis() - started);
        return connector;
    }

    /**
     * 3) PROBE：探测器确认系统；结论写回 URL，可按置信度修正端口推断的连接器与型号。
     *
     * <p>判定优先级：用户显式指定的 connector 不动；否则置信度足够的探测结论优先于
     * 端口指纹推断。这是"探测是核心"的落点——端口只是候选，探测才定终局。</p>
     */
    private MucpUrl probe(MucpUrl seeded, ResolvedEndpoint resolved) throws MucpException {
        boolean explicitConnector = ResolvedEndpoint.USER.equals(
                resolved.getSources().get("connector"));

        ProbeRequest request = new ProbeRequest(seeded,
                explicitConnector ? Collections.singletonList(resolved.getConnectorId())
                        : Collections.<String>emptyList(),
                config.runtime().isMock(), config.runtime().getRequestTimeoutMs(),
                Collections.<String, String>emptyMap())
                .withHint("connector.explicit", String.valueOf(explicitConnector));

        SystemDescriptor descriptor = config.probeEngine().probe(request);
        MucpUrl adopted = adopt(seeded, resolved, descriptor, explicitConnector);
        return ProbeReport.apply(adopted, descriptor);
    }

    /**
     * 探测结论改判：连接器或型号与解析结果不一致且置信度足够时，以探测为准。
     * 驱动随之换成新连接器的默认驱动，旧驱动类名必须清掉，否则会加载错类。
     */
    private MucpUrl adopt(MucpUrl url, ResolvedEndpoint resolved, SystemDescriptor descriptor,
                          boolean explicitConnector) {
        if (explicitConnector || descriptor == null || !descriptor.isRecognized()
                || !descriptor.isConfident(ADOPT_CONFIDENCE)) {
            return url;
        }
        String system = descriptor.getSystemType();
        String connector = descriptor.getConnector();
        if (connector == null || config.getCatalog().connector(connector) == null) {
            connector = config.getCatalog().connectorOfSystem(system);
        }
        if (connector == null || config.getCatalog().connector(connector) == null) {
            return url;
        }
        boolean sameConnector = connector.equals(resolved.getConnectorId());
        boolean sameSystem = system != null && system.equals(resolved.getSystemKey());
        if (sameConnector && sameSystem) {
            return url.getHomeUrl() == null && descriptor.getHomeUrl() != null
                    ? url.withResolved(connector, system, resolved.getMucpDriverId(),
                    resolved.getVersion(), resolved.getCredentialRef(), resolved.getAuth(),
                    descriptor.getHomeUrl())
                    : url;
        }

        DriverDescriptor driver = defaultDriver(connector);
        if (driver == null) {
            LOG.warn("probe adopted system={} but connector={} has no driver, keep resolved={}",
                    system, connector, resolved.getConnectorId());
            return url;
        }
        LOG.info("probe overrides resolve connector {}:{} -> {}:{} confidence={} evidence={}",
                resolved.getConnectorId(), resolved.getSystemKey(), connector, system,
                descriptor.getConfidence(), descriptor.getEvidence());
        return url.withResolved(connector, system, driver.getId(),
                descriptor.attribute("version"), resolved.getCredentialRef(),
                resolved.getAuth(), descriptor.getHomeUrl() == null
                        ? resolved.getHomeUrl() : descriptor.getHomeUrl())
                .withParam("driverClass", driver.getClassName());
    }

    private DriverDescriptor defaultDriver(String connectorId) {
        try {
            return config.driverRegistry().defaultFor(connectorId);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 5) LOAD 的产物回写 URL：驱动建连时按类名复用同一个 Class，不再二次加载。 */
    private MucpUrl reuse(MucpUrl url, Class<?> driverClass) {
        return driverClass == null ? url : url.withParam("driverClass", driverClass.getName());
    }

    /** 4) VERIFY：驱动描述符必须存在且通过签名校验。 */
    private DriverDescriptor verify(MucpUrl url) throws MucpException {
        DriverDescriptor descriptor = config.driverRegistry().descriptor(url.getDriverId());
        if (descriptor == null || descriptor.getDriver() == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动未注册: " + url.getDriverId());
        }
        IntegrityVerifier.verify(descriptor, config.runtime().getSigningSecret());
        return descriptor;
    }

    public MucpDriverManager driverManager() {
        return driverManager;
    }
}
