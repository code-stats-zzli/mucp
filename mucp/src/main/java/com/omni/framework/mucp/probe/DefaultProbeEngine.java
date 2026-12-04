package com.omni.framework.mucp.probe;

import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.connector.ConnectorSpi;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.resolver.ConnectorRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 默认探测引擎：按 order 依次执行探测器，同一系统的结论合并，取置信度最高者。
 *
 * <pre>
 *   ProbeRequest
 *     ├─ tcp-fingerprint        抓横幅，给型号 / 版本 / 证据      (order 10)
 *     ├─ connector:*            连接器自述协议                    (order 200)
 *     └─ 用户自定义 Probe       握手解析 / 证书 / 扫描 ...         (任意 order)
 *   → 按 systemKey 分组 merge → 置信度最高 → ProbeVerdict
 * </pre>
 *
 * <p>为什么必须合并而不是"取第一个"：TCP 横幅能给出型号与版本，连接器能给出能力线索，
 * 两者互补。丢掉任何一边，后续的驱动选择与参数都会缺信息。</p>
 */
public class DefaultProbeEngine implements ProbeEngine {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultProbeEngine.class);

    private final List<Probe> probes = new CopyOnWriteArrayList<Probe>();

    public DefaultProbeEngine(ConnectorRegistry registry, MucpCatalog catalog) {
        if (catalog != null) {
            probes.add(new TcpFingerprintProbe(catalog.fingerprints()));
        }
        if (registry != null) {
            for (ConnectorSpi connector : registry.all()) {
                probes.add(new ConnectorProbe(connector));
            }
        }
    }

    @Override
    public void register(Probe probe) {
        if (probe != null) {
            probes.add(probe);
        }
    }

    @Override
    public ProbeVerdict probe(ProbeRequest request) throws MucpException {
        boolean explicit = request.hasCandidates();
        List<String> attempted = new ArrayList<String>();
        Map<String, ProbeVerdict> merged = new LinkedHashMap<String, ProbeVerdict>();
        ProbeVerdict reachableOnly = null;
        MucpException failure = null;

        for (Probe probe : ordered()) {
            if (!probe.supports(request)) {
                continue;
            }
            try {
                ProbeVerdict verdict = probe.probe(request);
                if (verdict == null) {
                    attempted.add(probe.id() + ":-");
                    continue;
                }
                if (!verdict.isRecognized()) {
                    // 只证明"端口可达"，作为兜底保留，不参与型号竞争
                    if (reachableOnly == null) {
                        reachableOnly = verdict;
                    }
                    attempted.add(probe.id() + ":reachable");
                    continue;
                }
                attempted.add(probe.id() + ":" + verdict.getConfidence());
                String key = verdict.getSystemKey().toLowerCase();
                ProbeVerdict existing = merged.get(key);
                if (existing == null) {
                    merged.put(key, verdict);
                } else {
                    existing.merge(verdict);
                }
            } catch (MucpException e) {
                attempted.add(probe.id() + ":error(" + e.getCode() + ")");
                LOG.debug("probe failed id={} endpoint={} code={}",
                        probe.id(), request.endpoint(), e.getCode());
                if (failure == null) {
                    failure = e;
                }
                // 显式指定连接器时，探测失败就是失败，不允许静默降级
                if (explicit && probe instanceof ConnectorProbe) {
                    throw e;
                }
            }
        }

        ProbeVerdict best = highest(merged.values());
        if (best == null) {
            if (reachableOnly != null) {
                reachableOnly.addEvidence(evidence(attempted));
                return reachableOnly;
            }
            if (failure != null) {
                throw failure;
            }
            ProbeVerdict unknown = ProbeVerdict.unknown("none");
            unknown.addEvidence(evidence(attempted));
            return unknown;
        }

        best.addEvidence(evidence(attempted));
        LOG.info("probe done endpoint={} system={} protocol={} confidence={} evidence={}",
                request.endpoint(), best.getSystemKey(), best.getProtocol(),
                best.getConfidence(), best.getEvidence());
        return best;
    }

    /** 按 order 升序执行；同 order 保持注册顺序。 */
    private List<Probe> ordered() {
        List<Probe> sorted = new ArrayList<Probe>(probes);
        Collections.sort(sorted, new Comparator<Probe>() {
            @Override
            public int compare(Probe left, Probe right) {
                return Integer.compare(left.order(), right.order());
            }
        });
        return sorted;
    }

    private static ProbeVerdict highest(Collection<ProbeVerdict> candidates) {
        ProbeVerdict best = null;
        for (ProbeVerdict candidate : candidates) {
            if (best == null || candidate.getConfidence() > best.getConfidence()) {
                best = candidate;
            }
        }
        return best;
    }

    /** 把"谁参与了、各自说了什么"写进证据，诊断时不用再猜。 */
    private static String evidence(List<String> attempted) {
        return "probes[" + String.join(",", attempted) + "]";
    }

    /** 探测引擎当前注册的探测器（诊断用）。 */
    public List<String> probeIds() {
        List<String> ids = new ArrayList<String>();
        for (Probe probe : ordered()) {
            ids.add(probe.id());
        }
        return ids;
    }
}
