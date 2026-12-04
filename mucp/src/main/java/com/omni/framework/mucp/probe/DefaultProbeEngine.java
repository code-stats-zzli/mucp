package com.omni.framework.mucp.probe;

import com.omni.framework.mucp.RuntimeOptions;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.connector.ConnectorSpi;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.SystemDescriptor;
import com.omni.framework.mucp.resolver.ConnectorRegistry;
import com.omni.framework.mucp.url.MucpUrl;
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
 *   → 按 systemType 分组 merge → 置信度最高 → SystemDescriptor
 * </pre>
 *
 * <p>为什么必须合并而不是"取第一个"：TCP 横幅能给出型号与版本，连接器能给出能力线索，
 * 两者互补。丢掉任何一边，后续的驱动选择与参数都会缺信息。</p>
 */
public class DefaultProbeEngine implements ProbeEngine {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultProbeEngine.class);

    /** 低于该置信度的结论不能单独用于改判端点归属，但仍会作为证据保留。 */
    public static final int MIN_CONFIDENCE = 50;

    private final ConnectorRegistry registry;
    private final RuntimeOptions runtime;
    private final List<Probe> probes = new CopyOnWriteArrayList<Probe>();

    public DefaultProbeEngine(ConnectorRegistry registry, MucpCatalog catalog, RuntimeOptions runtime) {
        this.registry = registry;
        this.runtime = runtime == null ? new RuntimeOptions() : runtime;
        if (catalog != null) {
            probes.add(new TcpFingerprintProbe(catalog.fingerprints()));
        }
        for (ConnectorSpi connector : registry.all()) {
            probes.add(new ConnectorProbe(connector));
        }
    }

    @Override
    public void register(Probe probe) {
        if (probe != null) {
            probes.add(probe);
        }
    }

    @Override
    public SystemDescriptor probe(MucpUrl url) throws MucpException {
        return probe(ProbeRequest.of(url, runtime));
    }

    @Override
    public SystemDescriptor probe(ProbeRequest request) throws MucpException {
        boolean explicit = "true".equalsIgnoreCase(request.hint("connector.explicit"));
        List<String> attempted = new ArrayList<String>();
        Map<String, SystemDescriptor> merged = new LinkedHashMap<String, SystemDescriptor>();
        SystemDescriptor reachableOnly = null;
        MucpException failure = null;

        for (Probe probe : ordered()) {
            if (!probe.supports(request)) {
                continue;
            }
            try {
                SystemDescriptor descriptor = probe.probe(request);
                if (descriptor == null) {
                    attempted.add(probe.id() + ":-");
                    continue;
                }
                if (!descriptor.isRecognized()) {
                    // 只证明"端口可达"，作为兜底保留，不参与型号竞争
                    if (reachableOnly == null) {
                        reachableOnly = descriptor;
                    }
                    attempted.add(probe.id() + ":reachable");
                    continue;
                }
                attempted.add(probe.id() + ":" + descriptor.getConfidence());
                String key = descriptor.getSystemType().toLowerCase();
                SystemDescriptor existing = merged.get(key);
                if (existing == null) {
                    merged.put(key, descriptor);
                } else {
                    existing.merge(descriptor);
                }
            } catch (MucpException e) {
                attempted.add(probe.id() + ":error(" + e.getCode() + ")");
                LOG.debug("probe failed id={} endpoint={} code={}",
                        probe.id(), request.url().endpoint(), e.getCode());
                if (failure == null) {
                    failure = e;
                }
                // 显式指定连接器时，探测失败就是失败，不允许静默降级
                if (explicit && probe instanceof ConnectorProbe) {
                    throw e;
                }
            }
        }

        SystemDescriptor best = highest(merged.values());
        if (best == null) {
            if (reachableOnly != null) {
                reachableOnly.setEvidence(evidence(attempted, reachableOnly.getEvidence()));
                return reachableOnly;
            }
            if (failure != null) {
                throw failure;
            }
            SystemDescriptor unknown = new SystemDescriptor("unknown", "unknown", null, 0);
            unknown.setNeedsCredential(Boolean.TRUE);
            unknown.setProbeId("none");
            unknown.setEvidence(evidence(attempted, null));
            return unknown;
        }

        best.setEvidence(evidence(attempted, best.getEvidence()));
        LOG.info("probe done endpoint={} system={} protocol={} confidence={} evidence={}",
                request.url().endpoint(), best.getSystemType(), best.getProtocol(),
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

    private static SystemDescriptor highest(Collection<SystemDescriptor> candidates) {
        SystemDescriptor best = null;
        for (SystemDescriptor candidate : candidates) {
            int confidence = candidate.getConfidence() == null ? 0 : candidate.getConfidence();
            int bestConfidence = best == null || best.getConfidence() == null
                    ? -1 : best.getConfidence();
            if (confidence > bestConfidence) {
                best = candidate;
            }
        }
        return best;
    }

    /** 把"谁参与了、各自说了什么"写进证据，诊断时不用再猜。 */
    private static String evidence(List<String> attempted, String existing) {
        String trace = "probes[" + String.join(",", attempted) + "]";
        return existing == null || existing.trim().isEmpty() ? trace : existing + " " + trace;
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
