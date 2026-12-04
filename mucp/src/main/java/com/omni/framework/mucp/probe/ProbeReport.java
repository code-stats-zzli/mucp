package com.omni.framework.mucp.probe;

import com.omni.framework.mucp.url.MucpUrl;

/**
 * 探测结论在 URL 上的只读快照：{@code probeId / probeConfidence / probeProtocol}。
 *
 * <p>只有三个字段，唯一写入者是编排器在 T3 之后的一次调用，<b>没有任何代码用它做决策</b>。
 * 证据、能力线索、版本这些有损信息不再编码进 URL——它们走 {@link ProbeVerdict} 对象，
 * 需要诊断时由编排器一次性输出。</p>
 */
public final class ProbeReport {

    public static final String P_PROBE = "probeId";
    public static final String P_CONFIDENCE = "probeConfidence";
    public static final String P_PROTOCOL = "probeProtocol";

    private ProbeReport() {
    }

    /** 写快照：结论为空时清掉旧标签，避免上一次探测的残留。 */
    public static MucpUrl apply(MucpUrl url, ProbeVerdict verdict) {
        return url == null ? null : url.withProbe(verdict);
    }

    /** 从 URL 读回快照；没有探测标签时返回 {@code null}。 */
    public static ProbeVerdict read(MucpUrl url) {
        if (url == null || url.param(P_PROBE) == null) {
            return null;
        }
        ProbeVerdict verdict = new ProbeVerdict();
        verdict.setProbeId(url.param(P_PROBE));
        verdict.setConfidence(integer(url.param(P_CONFIDENCE)));
        verdict.setProtocol(url.param(P_PROTOCOL));
        verdict.setSystemKey(url.getSystemType());
        verdict.setConnectorId(url.getConnectorId());
        verdict.setRecognized(url.getSystemType() != null);
        return verdict;
    }

    public static boolean present(MucpUrl url) {
        return url != null && url.param(P_PROBE) != null;
    }

    private static int integer(String value) {
        if (value == null || value.trim().isEmpty()) {
            return 0;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
