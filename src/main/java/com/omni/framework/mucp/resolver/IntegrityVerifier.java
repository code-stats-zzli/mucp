package com.omni.framework.mucp.resolver;

import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.ConnectorManifest;
import com.omni.framework.mucp.util.Hashes;

/**
 * 连接器供应链校验：SHA-256 完整性 + HMAC-SHA256 签名。
 * 校验失败 MUST 返回 MUCP_CONNECTOR_INTEGRITY_FAILED 且拒绝加载。
 *
 * <p>参考实现以 manifest 声明载荷作为校验对象；生产部署应改为对实际下载包字节计算哈希，
 * 并将签名校验替换为分发方公钥验签。</p>
 */
public final class IntegrityVerifier {

    private IntegrityVerifier() {
    }

    public static void verify(ConnectorManifest manifest, String signingSecret) throws MucpException {
        manifest.validate();
        String payload = manifest.signedContent();

        String actualHash = Hashes.sha256(payload);
        if (!Hashes.secureEquals(actualHash, manifest.getSha256())) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED,
                    "连接器 SHA-256 校验失败: " + manifest.getId());
        }

        String actualSignature = Hashes.hmacSha256(payload, signingSecret);
        if (!Hashes.secureEquals(actualSignature, manifest.getSignature())) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED,
                    "连接器签名校验失败: " + manifest.getId());
        }
    }
}
