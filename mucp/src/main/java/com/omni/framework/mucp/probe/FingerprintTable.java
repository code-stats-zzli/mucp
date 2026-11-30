package com.omni.framework.mucp.probe;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 配置驱动的指纹表：内置规则 + 用户规则按 key 覆盖合并。
 *
 * <p>这是 {#link PortFingerprint} 的可配置替代。内置 PortFingerprint 保留为
 * 静态默认值来源（内置默认配置引用它生成的规则），运行时一律查本表。</p>
 */
public final class FingerprintTable {

    private final Map<String, FingerprintRule> rules = new LinkedHashMap<String, FingerprintRule>();

    public FingerprintTable() {
    }

    /** 从旧版硬编码表生成默认规则，作为配置文件缺失时的兜底。 */
    public static FingerprintTable defaults() {
        FingerprintTable table = new FingerprintTable();
        for (Map.Entry<Integer, String> entry : PortFingerprint.all().entrySet()) {
            int port = entry.getKey();
            FingerprintRule rule = new FingerprintRule("default-" + port, port,
                    entry.getValue(), PortFingerprint.protocol(port), PortFingerprint.confidence(port));
            table.add(rule);
        }
        return table;
    }

    /** 批量加入规则，同 key 覆盖（后加入者胜出）。 */
    public void addAll(Collection<FingerprintRule> incoming) {
        if (incoming == null) {
            return;
        }
        for (FingerprintRule rule : incoming) {
            if (rule != null && rule.getSystemType() != null) {
                rules.put(rule.key(), rule);
            }
        }
    }

    public void add(FingerprintRule rule) {
        addAll(Collections.singletonList(rule));
    }

    /** 按匹配强度/优先级返回第一条命中的规则。 */
    public FingerprintRule match(int port) {
        List<FingerprintRule> candidates = new ArrayList<FingerprintRule>();
        for (FingerprintRule rule : rules.values()) {
            if (rule.matches(port)) {
                candidates.add(rule);
            }
        }
        Collections.sort(candidates);
        return candidates.isEmpty() ? null : candidates.get(0);
    }

    public String systemType(int port) {
        FingerprintRule rule = match(port);
        return rule == null ? null : rule.getSystemType();
    }

    public String protocol(int port) {
        FingerprintRule rule = match(port);
        return rule == null ? null : rule.getProtocol();
    }

    public int confidence(int port) {
        FingerprintRule rule = match(port);
        return rule == null ? 20 : rule.getConfidence();
    }

    public Collection<FingerprintRule> all() {
        return Collections.unmodifiableCollection(new ArrayList<FingerprintRule>(rules.values()));
    }

    public int size() {
        return rules.size();
    }
}
