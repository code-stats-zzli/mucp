package com.omni.framework.mucp.builder;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.driver.DriverDescriptor;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.driver.MucpDriverManager;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.probe.ProbeReport;
import com.omni.framework.mucp.probe.ProbeRequest;
import com.omni.framework.mucp.probe.ProbeVerdict;
import com.omni.framework.mucp.resolver.EndpointFacts;
import com.omni.framework.mucp.resolver.EndpointResolver;
import com.omni.framework.mucp.resolver.IntegrityVerifier;
import com.omni.framework.mucp.spec.EndpointSpec;
import com.omni.framework.mucp.url.MucpUrl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Properties;

/**
 * 内部编排器：把「意图 → 事实 → 活连接」拆成七阶段模板，会话不在本类职责内。
 *
 * <pre>
 *   0 ASSEMBLE 启动期完成（目录 + 驱动表），不在每次建连里
 *   1 PARSE    String / EndpointConfig / (url, props) → EndpointSpec        T1
 *   2 RESOLVE  EndpointSpec + Catalog → EndpointFacts                       T2（纯函数）
 *   3 PROBE    EndpointFacts → ProbeVerdict → facts.merge(verdict)          合并规则唯一入口
 *   4 VERIFY   驱动描述符签名校验
 *   5 LOAD     loadDriver(id) + driver.load()，已登记即复用
 *   6 CONNECT  facts.toUrl()(T3) + 快照 → MucpDriverManager.getConnection
 * </pre>
 *
 * <p>没有任何一步把中间结果编码进 URL 再读回来：URL 只在 T3 生成一次，之后只作为建连入参。
 * 探测结论以对象传递，URL 上只留三个只读快照字段。</p>
 *
 * <p>没有独立的"授权"步骤：授权方案是建连入参（URL 上的策略），连接构造完成即带授权态，
 * 上层拿不到"已连接未授权"的中间态。</p>
 */
public class MucpConnectorBuilder {

    private static final Logger LOG = LoggerFactory.getLogger(MucpConnectorBuilder.class);

    private final MucpConfig config;

    public MucpConnectorBuilder(MucpConfig config) {
        this.config = config;
    }

    /** 七阶段模板：URL + props → 完整活连接（PARSE 在 {@link EndpointSpec} 里完成）。 */
    public MucpConnector build(String url, Properties props) throws MucpException {
        return build(EndpointSpec.of("adhoc", url, props));
    }

    public MucpConnector build(EndpointSpec spec) throws MucpException {
        EndpointFacts facts = EndpointResolver.resolve(spec, config.getCatalog());   // 2 RESOLVE
        return build(facts);
    }

    /** 从已解析事实建连：跳过 PARSE/RESOLVE，直接 PROBE → VERIFY → LOAD → CONNECT。 */
    public MucpConnector build(EndpointFacts facts) throws MucpException {
        long started = System.currentTimeMillis();

        ProbeVerdict verdict = probe(facts);                                        // 3 PROBE
        EndpointFacts merged = facts.merge(verdict, config.getCatalog());
        DriverDescriptor driver = verify(merged.getDriverId());                     // 4 VERIFY
        MucpDriver loaded = MucpDriverManager.loadDriver(driver.getId());           // 5 LOAD
        loaded.load();

        MucpUrl url = ProbeReport.apply(merged.toUrl(), verdict);                   // 6 T3 + 快照
        Credential credential = config.credentialVault().resolve(merged.getCredentialRef());
        MucpConnector connector = MucpDriverManager.getConnection(url, credential); // 7 CONNECT

        LOG.info("connector built connector={} system={} driver={} confidence={} probes={} elapsedMs={}",
                merged.getConnectorId(), merged.getSystemKey(), driver.getId(),
                verdict == null ? 0 : verdict.getConfidence(),
                verdict == null ? null : verdict.getProbeId(),
                System.currentTimeMillis() - started);
        if (verdict != null && verdict.getEvidence() != null) {
            LOG.debug("probe evidence endpoint={}:{} {}", merged.getHost(), merged.getPort(),
                    verdict.getEvidence());
        }
        return connector;
    }

    /**
     * 3) PROBE：探测器确认系统；结论交给 {@link EndpointFacts#merge} 决定是否改判。
     *
     * <p>探测失败不阻断建连（置信度 0 即视为无结论），但用户显式点名连接器时，
     * 该连接器探测失败就是失败——不允许静默降级。</p>
     */
    private ProbeVerdict probe(EndpointFacts facts) throws MucpException {
        return config.probeEngine().probe(ProbeRequest.of(facts, config.runtime()));
    }

    /** 4) VERIFY：驱动描述符必须存在且通过签名校验。 */
    private DriverDescriptor verify(String driverId) throws MucpException {
        DriverDescriptor descriptor = config.driverRegistry().descriptor(driverId);
        if (descriptor == null || descriptor.getDriver() == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动未注册: " + driverId);
        }
        IntegrityVerifier.verify(descriptor, config.runtime().getSigningSecret());
        return descriptor;
    }
}
