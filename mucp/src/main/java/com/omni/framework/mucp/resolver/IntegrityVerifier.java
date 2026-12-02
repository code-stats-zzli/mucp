package com.omni.framework.mucp.resolver;

import com.omni.framework.mucp.RuntimeConfig;
import com.omni.framework.mucp.driver.DriverDescriptor;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.util.Hashes;

/**
 * 供应链校验：校验对象已从"连接器清单"迁移到"驱动描述符"。
 *
 * <p>连接器 manifest 只描述能力，不含哈希/签名/下载地址；下载 URL、SHA-256、
 * HMAC 签名属于驱动自身配置（{@link RuntimeConfig.DriverConfig}）。因此：
 * <ul>
 *   <li>{@link #verify(DriverDescriptor, String)} 校验驱动描述签名（builtin/classpath
 *       来源无签名时视为内置可信，跳过）；</li>
 *   <li>{@link #verifyJar(byte[], String)} 校验下载驱动包字节摘要；</li>
 *   <li>{@link #validate(ConnectorManifest)} 仅做 manifest 字段合法性检查。</li>
 * </ul>
 * 校验失败 MUST 返回 MUCP_CONNECTOR_INTEGRITY_FAILED 且拒绝加载。</p>
 */
public final class IntegrityVerifier {

    private IntegrityVerifier() {
    }

    /** manifest 只做字段合法性检查，不再校验签名（签名归驱动）。 */
    public static void validate(ConnectorManifest manifest) throws MucpException {
        manifest.validate();
    }

    /**
     * 驱动描述签名校验。download 来源必须声明 signature；其余来源无签名时跳过。
     */
    public static void verify(DriverDescriptor descriptor, String signingSecret) throws MucpException {
        if (descriptor == null) {
            return;
        }
        String signature = descriptor.getSignature();
        String sha256 = descriptor.getSha256();
        boolean download = "download".equalsIgnoreCase(descriptor.getSource());
        if (signature == null || signature.trim().isEmpty()) {
            if (download) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED,
                        "download 驱动缺少 signature: " + descriptor.getId());
            }
            return;
        }
        String actual = Hashes.hmacSha256(descriptor.signedContent(), signingSecret);
        if (!Hashes.secureEquals(actual, signature)) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED,
                    "驱动描述签名校验失败: " + descriptor.getId());
        }
        if (download && (sha256 == null || sha256.trim().isEmpty())) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED,
                    "download 驱动缺少 sha256（jar 摘要）: " + descriptor.getId());
        }
    }

    /** 下载驱动包字节摘要校验。 */
    public static void verifyJar(byte[] bytes, String expectedSha256) throws MucpException {
        if (expectedSha256 == null || expectedSha256.trim().isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED,
                    "下载驱动缺少 sha256（jar 摘要）");
        }
        if (!Hashes.secureEquals(Hashes.sha256(bytes), expectedSha256)) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED,
                    "下载驱动包 SHA-256 校验失败");
        }
    }
}
