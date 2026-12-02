package com.omni.framework.mucp.spring;

import com.omni.framework.mucp.RuntimeConfig;
import com.omni.framework.mucp.util.YamlConfigLoader;
import org.springframework.core.env.Environment;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Map;

/**
 * Spring 侧配置装配：底层目录 → 额外目录 → application.yml 的 mucp.* → 编程式覆盖。
 *
 * <p>四层都由同一个 {@link YamlConfigLoader#applyRaw} 处理，因此 application.yml 里的
 * 写法和 mucp-default.yml 完全一致（connectors / mucpDrivers / fingerprints /
 * endpoints / credentials …），没有第二套 DSL。</p>
 */
public final class MucpConfigAdapter {

    private MucpConfigAdapter() {
    }

    /** 组装但<b>不校验</b>：留给 customizer 改完再统一 finish。 */
    public static RuntimeConfig toRuntimeConfig(MucpProperties properties, Environment environment) {
        RuntimeConfig config = YamlConfigLoader.loadBase(properties.getBaseConfig());

        String overlay = properties.getOverlayConfig();
        if (overlay != null && !overlay.trim().isEmpty()) {
            applyFile(config, overlay.trim());
        }

        Map<String, Object> tree = MucpPropertyTree.collect(environment, "mucp");
        if (!tree.isEmpty()) {
            YamlConfigLoader.applyRaw(config, tree);
        }
        config.setConfigPath("spring-boot:" + describe(properties));
        return config;
    }

    private static void applyFile(RuntimeConfig config, String source) {
        String path = source.startsWith("file:") ? source.substring("file:".length()) : source;
        File file = new File(path);
        if (!file.isFile()) {
            throw new IllegalStateException("mucp.overlay-config 不存在: " + source);
        }
        Object root;
        try {
            root = new org.yaml.snakeyaml.Yaml().load(new FileInputStream(file));
        } catch (IOException e) {
            throw new IllegalStateException("读取 mucp.overlay-config 失败: " + source, e);
        }
        if (root instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> values = (Map<String, Object>) root;
            YamlConfigLoader.applyRaw(config, values);
        }
    }

    private static String describe(MucpProperties properties) {
        return properties.getBaseConfig() + (properties.getOverlayConfig() == null
                ? "" : " + " + properties.getOverlayConfig()) + " + application.yml";
    }
}
