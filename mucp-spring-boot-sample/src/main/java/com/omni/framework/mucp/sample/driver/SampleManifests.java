package com.omni.framework.mucp.sample.driver;

import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.util.Hashes;

import java.util.Arrays;
import java.util.List;

/**
 * 示例驱动清单自签工具。
 *
 * <p>注意：示例驱动内嵌了与内置默认一致的签名密钥，只为让 demo 开箱可跑。
 * 生产环境应由构建流水线生成 manifest 并用独立密钥签名，驱动类不应持有密钥。</p>
 */
public final class SampleManifests {

    public static final String DEMO_SECRET = "mucp-dev-signing-secret-change-me";

    private SampleManifests() {
    }

    public static ConnectorManifest signed(String id, String version, String entry,
                                           List<String> protocols, List<String> systemTypes,
                                           List<String> capabilities) {
        ConnectorManifest manifest = new ConnectorManifest();
        manifest.setId(id);
        manifest.setVersion(version);
        manifest.setName(id);
        manifest.setDescription("Spring Boot sample driver " + id);
        manifest.setEntry(entry);
        manifest.setProtocols(protocols);
        manifest.setSystemTypes(systemTypes);
        manifest.setPermissions(Arrays.asList("network", "credential-inject"));
        manifest.setCapabilityHint(capabilities);
        manifest.setSigner("sample-demo-self-signed");

        String payload = manifest.signedContent();
        manifest.setSha256(Hashes.sha256(payload));
        manifest.setSignature(Hashes.hmacSha256(payload, DEMO_SECRET));
        return manifest;
    }
}
