package com.omni.framework.mucp.builder;

import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.driver.DriverDescriptor;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.probe.ProbeVerdict;
import com.omni.framework.mucp.resolver.EndpointFacts;
import com.omni.framework.mucp.spec.EndpointSpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Properties;

/**
 * 建连编排模板：六阶段固定骨架，阶段实现由子类给出。
 *
 * <pre>
 *   1 PARSE    String / EndpointConfig / (url, props) → EndpointSpec        T1
 *   2 RESOLVE  EndpointSpec + Catalog → EndpointFacts                       T2
 *   3 PROBE    FactsDraft → ProbeVerdict（只读探测）
 *   3' SETTLE  (Draft, Verdict) → Facts 定稿；merge 的唯一落点
 *   4 VERIFY   驱动描述符存在 + 签名校验
 *   5 LOAD     确认运行期驱动实例存在（不 Class.forName）
 *   6 CONNECT  Facts → URL（T3）+ 凭证 → 驱动建连
 * </pre>
 *
 * <p>三个入口（URL+props / Spec / Facts）都是 {@code final}，内部归一到同一个
 * {@link #build(EndpointFacts)} 骨架；子类只实现阶段方法，改不了流程顺序。
 * 默认实现见 {@link DefaultConnectionBuilder}（基于 {@code MucpConfig}）。</p>
 *
 * <p><b>骨架里不出现转换细节</b>：合并、编码 URL、解析凭证都由实现方收在对应阶段方法内，
 * 模板只负责"什么时候调用谁"。</p>
 *
 * <p><b>类加载不在本层</b>：LOAD 只保证 {@link MucpDriver} 实例可用；底层驱动类由
 * {@link MucpDriver#getConnection} 建连时加载。</p>
 *
 * <p><b>产物只有连接</b>：本层不产出能力语句——{@code connection.statement()} 才是
 * 能力入口（JDBC 的 {@code createStatement()} 在连接上，不在 DriverManager 上）。</p>
 */
public abstract class AbstractConnectionBuilder {

    private static final Logger LOG = LoggerFactory.getLogger(AbstractConnectionBuilder.class);

    // ------------------------------------------------------------------
    // 入口：三种输入归一后进同一骨架
    // ------------------------------------------------------------------

    /** 1) PARSE：URL + props → 意图。 */
    public final MucpConnection build(String url, Properties props) throws MucpException {
        return build(spec(url, props));
    }

    /** 2) RESOLVE 后进骨架。 */
    public final MucpConnection build(EndpointSpec spec) throws MucpException {
        return build(resolve(spec));
    }

    /**
     * 模板方法：PROBE → VERIFY → LOAD → CONNECT。
     *
     * <p>只做阶段调用、计时与日志；子类覆写阶段方法即可替换某一步的行为。</p>
     */
    public final MucpConnection build(EndpointFacts facts) throws MucpException {
        long started = System.currentTimeMillis();

        ProbeVerdict verdict = probe(facts);                                 // 3 PROBE
        EndpointFacts merged = settle(facts, verdict);                       // 3' SETTLE：唯一改判落点
        DriverDescriptor descriptor = verify(merged);                        // 4 VERIFY
        MucpDriver driver = lookupDriver(descriptor);                                // 5 LOAD
        MucpConnection connection = connect(merged, verdict, driver);          // 6 CONNECT

        logBuilt(merged, verdict, descriptor, started);
        return connection;
    }

    // ------------------------------------------------------------------
    // 六阶段契约
    // ------------------------------------------------------------------

    /**
     * 1) PARSE：URL 串 + props → 意图对象。
     *
     * <p>默认按 {@code adhoc} 来源归一；配置端点等需要保留来源名的实现可覆写。</p>
     */
    protected EndpointSpec spec(String url, Properties props) {
        return EndpointSpec.of("adhoc", url, props);
    }

    /** 2) RESOLVE：意图 + 目录 → 事实（纯函数，不触发 IO）。 */
    protected abstract EndpointFacts resolve(EndpointSpec spec) throws MucpException;

    /** 3) PROBE：认系统与协议，返回结论；无结论实现应返回 null 而非抛错。 */
    protected abstract ProbeVerdict probe(EndpointFacts facts) throws MucpException;

    /**
     * 3') SETTLE：把探测结论并入事实，产出定稿（改判规则由实现方决定）。
     *
     * <p>这是 {@code EndpointFacts} 从草稿变为只读事实的唯一落点；之后所有阶段
     * （VERIFY / LOAD / CONNECT）都只看定稿。</p>
     */
    protected abstract EndpointFacts settle(EndpointFacts facts, ProbeVerdict verdict);

    /** 4) VERIFY：驱动描述符存在且通过供应链校验。 */
    protected abstract DriverDescriptor verify(EndpointFacts facts) throws MucpException;

    /** 5) LOAD：确认运行期驱动实例可用，不做类加载。 */
    protected abstract MucpDriver lookupDriver(DriverDescriptor descriptor) throws MucpException;

    /** 6) CONNECT：编码 URL、解析凭证、交给驱动一步建连（授权随建连完成）。 */
    protected abstract MucpConnection connect(EndpointFacts facts, ProbeVerdict verdict,
                                             MucpDriver driver) throws MucpException;

    /** 建连诊断：默认一行汇总 + 证据；需要接审计或指标的实现可覆写。 */
    protected void logBuilt(EndpointFacts facts, ProbeVerdict verdict,
                            DriverDescriptor descriptor, long started) {
        LOG.info("connection built connector={} system={} driver={} confidence={} probes={} elapsedMs={}",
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
