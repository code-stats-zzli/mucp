package com.omni.framework.mucp.spring;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Spring Boot 侧的唯一绑定入口：只放"从哪读"，不放"读什么"。
 *
 * <p>目录、端点、凭证这些结构性配置全部走 {@code mucp.*} 的原始树
 * （见 {@link MucpPropertyTree}），因为底层驱动字段就叫 {@code class}，
 * 它没法用 JavaBean 属性绑定（{@code getClass()} 是只读的）。
 * 这样做还有个好处：application.yml 与 mucp-default.yml 是<b>同一份 schema</b>，
 * 上层永远按同一套规则覆盖下层。</p>
 */
@ConfigurationProperties(prefix = "mucp")
public class MucpProperties {

    /** 底层目录来源：classpath:xxx.yml / file:/path/to.yml / 空字符串表示不读内置目录。 */
    private String baseConfig = "classpath:mucp-default.yml";

    /** 可选：额外的目录文件，顺序在 baseConfig 之后、application.yml 之前。 */
    private String overlayConfig;

    public String getBaseConfig() {
        return baseConfig;
    }

    public void setBaseConfig(String baseConfig) {
        this.baseConfig = baseConfig;
    }

    public String getOverlayConfig() {
        return overlayConfig;
    }

    public void setOverlayConfig(String overlayConfig) {
        this.overlayConfig = overlayConfig;
    }
}
