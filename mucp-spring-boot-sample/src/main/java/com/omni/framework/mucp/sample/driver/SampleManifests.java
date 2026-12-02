package com.omni.framework.mucp.sample.driver;

import com.omni.framework.mucp.message.ConnectorManifest;

import java.util.Arrays;
import java.util.List;

/**
 * 示例：手工构造连接器能力清单。
 *
 * <p>清单只描述连接器能力（协议/系统类型/入口/权限/能力线索），
 * 不含驱动类名、版本、下载 URL、哈希与签名——这些由 driver 配置自行管理，
 * 并在驱动加载（builtin/classpath/download/database 四种来源）时处理。</p>
 */
public final class SampleManifests {

    private SampleManifests() {
    }

    public static ConnectorManifest of(String id, String version, String entry,
                                       List<String> protocols, List<String> systemTypes,
                                       List<String> capabilities) {
        ConnectorManifest manifest = new ConnectorManifest();
        manifest.setId(id);
        manifest.setVersion(version);
        manifest.setName(id);
        manifest.setDescription("Spring Boot sample connector " + id);
        manifest.setEntry(entry);
        manifest.setProtocols(protocols);
        manifest.setSystemTypes(systemTypes);
        manifest.setPermissions(Arrays.asList("network", "credential-inject"));
        manifest.setCapabilityHint(capabilities);
        manifest.setMinRuntimeVersion("1.0.0");
        return manifest;
    }
}
