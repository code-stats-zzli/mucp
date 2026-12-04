package com.omni.framework.mucp.probe;

import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.SystemDescriptor;

/**
 * 探测器 SPI：一种"看到端点后怎么确认它是什么"的实现。
 *
 * <p>这是流程里最该保留扩展点的一步——端口归属只是猜测，真正决定后续驱动、参数、
 * 能力的是探测结论。内置两类实现：
 * <ul>
 *   <li>{@code TcpFingerprintProbe}：连上去抓横幅，按目录服务规则匹配型号与版本；</li>
 *   <li>{@code ConnectorProbe}：让连接器自述协议（HTTP 状态、IMAP 问候、握手包）。</li>
 * </ul>
 * 后期要加 MySQL 握手解析、SSH 算法协商、SNMP、TLS 证书、甚至跨网段扫描，
 * 新增一个 {@code Probe} 并注册即可，不用改流程与引擎。</p>
 *
 * <p>实现要求：只读、无副作用、遵守 {@link ProbeRequest#timeoutMs()}。</p>
 */
public interface Probe {

    /** 探测器唯一 id，会写进探测结果与诊断输出。 */
    String id();

    /**
     * 执行顺序：小的先跑。先跑证据型探测（TCP 横幅），再跑协议型探测（连接器），
     * 让后面的探测能复用前面的证据。
     */
    default int order() {
        return 100;
    }

    /** 是否适用于本次探测：按候选连接器、mock、端口等自行判断。 */
    default boolean supports(ProbeRequest request) {
        return true;
    }

    /**
     * 执行探测。允许返回 {@code null} 表示"我看不出来"，由引擎继续尝试其他探测器；
     * 抛出 {@link MucpException} 表示探测过程本身失败（不可达、超时），由引擎按场景决定上报或跳过。
     */
    SystemDescriptor probe(ProbeRequest request) throws MucpException;
}
