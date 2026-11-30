package com.omni.framework.mucp.spring;

import com.omni.framework.mucp.RuntimeConfig;

/**
 * 编程式覆盖点：在 RuntimeConfig 构建完成、驱动注册表创建之前执行。
 *
 * <p>典型用途：运行时计算 download 驱动的 sha256 / signature，或用 Spring Bean 覆盖
 * 某个驱动的 authStrategy。多个实现按 {@code @Order} 顺序执行，后者覆盖前者。</p>
 */
public interface MucpDriverCustomizer {

    void customize(RuntimeConfig config);
}
