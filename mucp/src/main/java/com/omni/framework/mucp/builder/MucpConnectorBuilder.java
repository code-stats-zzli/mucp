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
 * 内部编排器：把「意图 → 事实 → 活连接」做成固定骨架的七阶段模板。
 *
 * <pre>
 *   0 ASSEMBLE 启动期完成（目录 + 驱动表），不在每次建连里
 *   1 PARSE    String / EndpointConfig / (url, props) → EndpointSpec        T1
 *   2 RESOLVE  EndpointSpec + Catalog → EndpointFacts                       T2（纯函数）
 *   3 PROBE    EndpointFacts → ProbeVerdict → facts.merge(verdict)          合并规则唯一入口
 *   4 VERIFY   驱动描述符存在 + 签名校验
 *   5 LOAD     确认运行期驱动实例存在（不 Class.forName）
 *   6 CONNECT  facts.toUrl()(T3) + 快照 → MucpDriver.getConnection
 * </pre>
 *
 * <p><b>模板方法</b>：{@link #build(EndpointFacts)} 是 final 骨架，方法体只有阶段调用与计时日志；
 * 合并结论、编码 URL、解析凭证这些转换各自收在对应阶段方法里，子类要换行为只覆写阶段方法。</p>
 *
 * <p><b>类加载不在本层</b>：这里只保证 {@link MucpDriver} 实例可用，
 * 底层驱动类（JDBC 驱动等）的 {@code Class.forName} 由 {@link MucpDriver#getConnection}
 * 在建连时触发——"谁使用、谁加载"，编排层不替驱动提前加载。</p>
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

    // ------------------------------------------------------------------
    // 入口：三条通道都收敛到同一个模板
    // ------------------------------------------------------------------

    /** URL + props → 活连接（T1 归一后进模板）。 */
    public final MucpConnector build(String url, Properties props) throws MucpException {
        return build(spec(url, props));
    }

    /** 已写完字段的意图 → 活连接（T2 解析后进模板）。 */
    public final MucpConnector build(EndpointSpec spec) throws MucpException {
        return build(resolve(spec));
    }

    /**
     * 模板方法：PROBE → VERIFY → LOAD → CONNECT 的固定骨架。
     *
     * <p>骨架内不出现任何表达式级转换（不 merge、不 toUrl、不 resolve 凭证），
     * 一律通过阶段方法完成；这样流程顺序只有一处，转换也各只有一处。</p>
     */
    public final MucpConnector build(EndpointFacts facts) throws MucpException {
        long started = System.currentTimeMillis();

        ProbeVerdict verdict = probe(facts);                                 // 3 PROBE
        EndpointFacts merged = adopt(facts, verdict);                        // 3' 采纳结论
        DriverDescriptor descriptor = verify(merged);                        // 4 VERIFY
        MucpDriver driver = load(descriptor);                                // 5 LOAD
        MucpConnector connector = connect(merged, verdict, driver);          // 6 CONNECT

        logBuilt(merged, verdict, descriptor, started);
        return connector;
    }

    // ------------------------------------------------------------------
    // 阶段方法（protected：可覆写，不改骨架）
    // ------------------------------------------------------------------

    /** 1) PARSE：URL 串 + props → 意图对象；读 Properties 的细节在 {@link EndpointSpec}。 */
    protected EndpointSpec spec(String url, Properties props) {
        return EndpointSpec.of("adhoc", url, props);
    }

    /** 2) RESOLVE：意图 + 目录 → 事实，纯函数，不触发任何 IO。 */
    protected EndpointFacts resolve(EndpointSpec spec) throws MucpException {
        return EndpointResolver.resolve(spec, config.getCatalog());
    }

    /**
     * 3) PROBE：探测器认系统与协议；结论交给 {@link EndpointFacts#merge} 决定是否改判。
     *
     * <p>探测失败不阻断建连（置信度 0 即视为无结论），但用户显式点名连接器时，
     * 该连接器探测失败就是失败——不允许静默降级。</p>
     */
    protected ProbeVerdict probe(EndpointFacts facts) throws MucpException {
        return config.probeEngine().probe(ProbeRequest.of(facts, config.runtime()));
    }

    /** 3') 采纳结论：改判规则（70 / 30 两档、用户显式不被覆盖）只在 merge 一处。 */
    protected EndpointFacts adopt(EndpointFacts facts, ProbeVerdict verdict) {
        return facts.merge(verdict, config.getCatalog());
    }

    /** 4) VERIFY：驱动描述符必须存在且通过签名校验（供应链，不是类加载）。 */
    protected DriverDescriptor verify(EndpointFacts facts) throws MucpException {
        String driverId = facts.getDriverId();
        DriverDescriptor descriptor = config.driverRegistry().descriptor(driverId);
        if (descriptor == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动未注册: " + driverId);
        }
        IntegrityVerifier.verify(descriptor, config.runtime().getSigningSecret());
        return descriptor;
    }

    /**
     * 5) LOAD：只确认运行期驱动实例存在，交给 CONNECT 使用。
     *
     * <p>不调 {@code loadDriver}、不调 {@code driver.load()}：本层不关心底层驱动类是否已加载，
     * 也不该替驱动提前 {@code Class.forName}。类加载发生在驱动自己的
     * {@link MucpDriver#getConnection} 内，失败也由驱动给出原因。</p>
     */
    protected MucpDriver load(DriverDescriptor descriptor) throws MucpException {
        MucpDriver driver = MucpDriverManager.driver(descriptor.getId());
        if (driver == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动实例不可用: " + descriptor.getId());
        }
        return driver;
    }

    /** 6) CONNECT：编码 URL（含探测快照）→ 解析凭证 → 驱动一步建连（授权随建连完成）。 */
    protected MucpConnector connect(EndpointFacts facts, ProbeVerdict verdict, MucpDriver driver)
            throws MucpException {
        return driver.getConnection(encode(facts, verdict), credential(facts));
    }

    // ------------------------------------------------------------------
    // 转换：只在被调用处发生一次
    // ------------------------------------------------------------------

    /** T3：事实 → URL 的唯一编码点；探测结论只写三个只读快照。 */
    private MucpUrl encode(EndpointFacts facts, ProbeVerdict verdict) {
        return ProbeReport.apply(facts.toUrl(), verdict);
    }

    /** 凭证引用 → 凭证；明文凭证的拒绝规则在凭证库里。 */
    private Credential credential(EndpointFacts facts) throws MucpException {
        return config.credentialVault().resolve(facts.getCredentialRef());
    }

    private void logBuilt(EndpointFacts facts, ProbeVerdict verdict,
                          DriverDescriptor descriptor, long started) {
        LOG.info("connector built connector={} system={} driver={} confidence={} probes={} elapsedMs={}",
                facts.getConnectorId(), facts.getSystemKey(), descriptor.getId(),
                verdict == null ? 0 : verdict.getConfidence(),
                verdict == null ? null : verdict.getProbeId(),
                System.currentTimeMillis() - started);
        if (verdict != null && verdict.getEvidence() != null) {
            LOG.debug("probe evidence endpoint={}:{} {}", facts.getHost(), facts.getPort(),
                    verdict.getEvidence());
        }
    }
}
