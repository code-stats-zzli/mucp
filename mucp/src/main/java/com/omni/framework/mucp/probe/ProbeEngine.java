package com.omni.framework.mucp.probe;

import com.omni.framework.mucp.error.MucpException;

/**
 * 探测引擎：把一次端点访问交给一组 {@link Probe}，汇总出唯一结论。
 *
 * <p>引擎负责执行顺序、结果合并、失败上报；<b>不负责改判端点归属</b>——
 * 那是 {@code EndpointFacts.merge(verdict, catalog)} 的事，规则只存在一处。</p>
 *
 * <p>探测失败不会被静默吞掉：显式指定连接器时失败即上报；自动探测时保留最后一次失败，
 * 在没有可用结论时抛出。</p>
 */
public interface ProbeEngine {

    ProbeVerdict probe(ProbeRequest request) throws MucpException;

    /** 注册自定义探测器；后期扩展探测能力只需这一步。 */
    void register(Probe probe);
}
