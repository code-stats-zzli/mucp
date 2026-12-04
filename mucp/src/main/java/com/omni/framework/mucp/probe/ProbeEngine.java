package com.omni.framework.mucp.probe;

import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.SystemDescriptor;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * 探测引擎：把一次端点访问交给一组 {@link Probe}，汇总出唯一结论。
 *
 * <p>两个入口：{@link #probe(ProbeRequest)} 是正式入口（带候选、超时、mock 与提示），
 * {@link #probe(MucpUrl)} 是便利入口。引擎负责执行顺序、结果合并、失败上报，
 * 不负责"用结论改 URL"——那是编排层的事。</p>
 *
 * <p>探测失败不会被静默吞掉：显式指定连接器时失败即上报；自动探测时保留最后一次失败，
 * 在没有可用结论时抛出。</p>
 */
public interface ProbeEngine {

    SystemDescriptor probe(ProbeRequest request) throws MucpException;

    SystemDescriptor probe(MucpUrl url) throws MucpException;

    /** 注册自定义探测器；后期扩展探测能力只需这一步。 */
    void register(Probe probe);
}
