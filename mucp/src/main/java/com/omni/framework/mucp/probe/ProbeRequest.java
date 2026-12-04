package com.omni.framework.mucp.probe;

import com.omni.framework.mucp.RuntimeOptions;
import com.omni.framework.mucp.message.Endpoint;
import com.omni.framework.mucp.resolver.EndpointFacts;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 探测输入：一次探测需要的全部信息。
 *
 * <p>探测器不该自己去 URL 里翻零散参数——端点事实、候选连接器、超时、mock 与上层提示
 * 都在这里。后期要加"探测端口段""多协议握手""代理探测"，只需扩展本对象，
 * 不用改 {@link Probe} 的签名。</p>
 */
public final class ProbeRequest {

    private final EndpointFacts facts;
    private final List<String> candidates;
    private final boolean mock;
    private final int timeoutMs;
    private final Map<String, String> hints;

    public ProbeRequest(EndpointFacts facts, List<String> candidates, boolean mock, int timeoutMs,
                        Map<String, String> hints) {
        this.facts = facts;
        this.candidates = candidates == null
                ? Collections.<String>emptyList()
                : Collections.unmodifiableList(new ArrayList<String>(candidates));
        this.mock = mock;
        this.timeoutMs = timeoutMs;
        this.hints = hints == null
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, String>(hints));
    }

    /**
     * 常规输入：候选连接器来自"用户是否点名"，mock 与超时来自运行时选项。
     *
     * <p>用户点名了连接器，探测就只能在这个连接器范围内确认；没点名才允许跨连接器改判。
     * 这条信息不再靠 {@code hint("connector.explicit")} 的字符串传递。</p>
     */
    public static ProbeRequest of(EndpointFacts facts, RuntimeOptions runtime) {
        return new ProbeRequest(facts, candidates(facts),
                runtime != null && runtime.isMock(),
                runtime == null ? 5000 : runtime.getRequestTimeoutMs(),
                Collections.<String, String>emptyMap());
    }

    /** 用户显式指定连接器时锁定候选；否则空列表表示"不限定"。 */
    public static List<String> candidates(EndpointFacts facts) {
        List<String> candidates = new ArrayList<String>();
        if (facts != null && EndpointFacts.USER.equals(facts.getSources().get("connector"))
                && facts.getConnectorId() != null) {
            candidates.add(facts.getConnectorId());
        }
        return candidates;
    }

    public ProbeRequest withCandidates(List<String> connectorIds) {
        return new ProbeRequest(facts, connectorIds, mock, timeoutMs, hints);
    }

    public ProbeRequest withTimeout(int timeout) {
        return new ProbeRequest(facts, candidates, mock, timeout, hints);
    }

    public ProbeRequest withHint(String key, String value) {
        Map<String, String> merged = new LinkedHashMap<String, String>(hints);
        if (key != null && value != null) {
            merged.put(key, value);
        }
        return new ProbeRequest(facts, candidates, mock, timeoutMs, merged);
    }

    public EndpointFacts facts() { return facts; }

    /** 控制面端点：端口在解析后必然已确定。 */
    public Endpoint endpoint() { return Endpoint.of(facts.getHost(), facts.getPort()); }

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
