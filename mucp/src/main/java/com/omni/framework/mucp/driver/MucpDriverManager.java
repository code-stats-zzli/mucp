package com.omni.framework.mucp.driver;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.resolver.IntegrityVerifier;
import com.omni.framework.mucp.url.MucpUrl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MUCP 驱动管理器：JDBC {@code DriverManager} 的对应物。
 *
 * <p>入参与底层驱动完全一致——只收 {@code url} 与 {@code credential}，不组装也不传递配置对象：
 * <pre>
 *   MucpConnector conn = driverManager.getConnection(url, credential);
 * </pre>
 * 内部只做三件事：认领驱动 → 确保依赖已加载（去重）→ 交给驱动建连。
 * 建连与授权都在驱动里完成，返回的 {@link MucpConnector} 一定已经授权成功。</p>
 */
public class MucpDriverManager {

    private static final Logger LOG = LoggerFactory.getLogger(MucpDriverManager.class);

    private final MucpConfig config;
    /** download 来源按 sha256 去重，同一 jar 只校验一次。 */
    private final Map<String, String> loadedJars = new ConcurrentHashMap<String, String>();

    public MucpDriverManager(MucpConfig config) {
        this.config = config;
    }

    /** 按 URL 上的凭证引用取凭证后建连。 */
    public MucpConnector getConnection(MucpUrl url) throws MucpException {
        return getConnection(url, config.authBroker().credential(url.getCredential()));
    }

    /** 取连接：驱动从 URL 自取端点与参数，凭证由上层传入；返回即授权成功。 */
    public MucpConnector getConnection(MucpUrl url, Credential credential) throws MucpException {
        DriverDescriptor descriptor = descriptor(url);
        load(descriptor);
        MucpConnector connector = descriptor.getDriver().getConnection(url, credential);
        LOG.info("connection established connector={} system={} driver={} id={} auth={}",
                url.getConnectorId(), url.getSystemType(), descriptor.getId(),
                connector.id(), connector.auth() == null ? null : connector.auth().getAuthScheme());
        return connector;
    }

    /** LOAD：确保真实依赖存在（类路径 / 下载 / 自定义），驱动内部按类缓存去重。 */
    public Class<?> load(DriverDescriptor descriptor) throws MucpException {
        if (descriptor == null || descriptor.getDriver() == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, "驱动未注册");
        }
        verifyIfNeeded(descriptor);
        return descriptor.getDriver().load();
    }

    /** URL 里的驱动 id 就是认领依据；不做目录推断，那属于解析与探测阶段。 */
    private DriverDescriptor descriptor(MucpUrl url) throws MucpException {
        String driverId = url.getDriverId();
        if (driverId == null || driverId.trim().isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "url 未解析出驱动，请先经过解析与探测: " + url.getRaw());
        }
        DriverDescriptor descriptor = config.driverRegistry().descriptor(driverId);
        if (descriptor == null || descriptor.getDriver() == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, "驱动未注册: " + driverId);
        }
        return descriptor;
    }

    /** download 来源先做签名与摘要校验，再按 sha256 去重；校验失败直接拒绝。 */
    private void verifyIfNeeded(DriverDescriptor descriptor) throws MucpException {
        if (!"download".equalsIgnoreCase(descriptor.getSource())) {
            return;
        }
        if (descriptor.getSha256() == null || descriptor.getSignature() == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED,
                    "download 驱动必须声明 sha256 与 signature: " + descriptor.getId());
        }
        if (loadedJars.get(descriptor.getSha256()) != null) {
            return;
        }
        IntegrityVerifier.verify(descriptor, config.getSigningSecret());
        loadedJars.put(descriptor.getSha256(), descriptor.getId());
    }

    /** 诊断：已通过完整性校验的下载驱动快照。 */
    public Collection<String> loadedDrivers() {
        return loadedJars.values();
    }
}
