package com.omni.framework.mucp.probe;

import com.omni.framework.mucp.url.MucpUrl;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 探测输入：一次探测需要的全部信息。
 *
 * <p>探测器不该自己去 URL 里翻零散参数——端点、候选连接器、超时、mock 与上层提示
 * 都在这里。后期要加"探测端口段""多协议握手""代理探测"，只需扩展本对象，
 * 不用改 {@link Probe} 的签名。</p>
 */
public final class ProbeRequest {

    private final MucpUrl url;
    private final List<String> candidates;
    private final boolean mock;
    private final int timeoutMs;
    private final Map<String, String> hints;

    public ProbeRequest(MucpUrl url, List<String> candidates, boolean mock, int timeoutMs,
                        Map<String, String> hints) {
        this.url = url;
        this.candidates = candidates == null
                ? Collections.<String>emptyList()
                : Collections.unmodifiableList(new ArrayList<String>(candidates));
        this.mock = mock;
        this.timeoutMs = timeoutMs;
        this.hints = hints == null
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, String>(hints));
    }

    /** 常规输入：候选连接器来自 URL，mock 与超时来自运行时选项。 */
    public static ProbeRequest of(MucpUrl url, com.omni.framework.mucp.RuntimeOptions runtime) {
        List<String> candidates = new ArrayList<String>();
        if (url.getConnectorId() != null && !url.getConnectorId().trim().isEmpty()) {
            candidates.add(url.getConnectorId().trim());
        }
        boolean mock = runtime != null && runtime.isMock();
        int timeoutMs = runtime == null ? 5000 : runtime.getRequestTimeoutMs();
        return new ProbeRequest(url, candidates, mock, timeoutMs,
                Collections.<String, String>emptyMap());
    }

    public ProbeRequest withCandidates(List<String> connectorIds) {
        return new ProbeRequest(url, connectorIds, mock, timeoutMs, hints);
    }

    public ProbeRequest withTimeout(int timeout) {
        return new ProbeRequest(url, candidates, mock, timeout, hints);
    }

    public ProbeRequest withHint(String key, String value) {
        Map<String, String> merged = new LinkedHashMap<String, String>(hints);
        if (key != null && value != null) {
            merged.put(key, value);
        }
        return new ProbeRequest(url, candidates, mock, timeoutMs, merged);
    }

    public MucpUrl url() { return url; }

    /** 候选连接器 id；空表示不限定，逐个探测取置信度最高。 */
    public List<String> candidates() { return candidates; }

    public boolean hasCandidates() { return !candidates.isEmpty(); }

    public boolean accepts(String connectorId) {
        return candidates.isEmpty() || candidates.contains(connectorId);
    }

    public boolean mock() { return mock; }

    public int timeoutMs() { return timeoutMs; }

    public String hint(String key) { return hints.get(key); }

    public Map<String, String> hints() { return hints; }
}
