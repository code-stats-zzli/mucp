package com.omni.framework.mucp.builder;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.driver.DriverDescriptor;
import com.omni.framework.mucp.driver.MucpDriver;
import com.omni.framework.mucp.driver.MucpDriverManager;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.probe.ProbeReport;
import com.omni.framework.mucp.probe.ProbeRequest;
import com.omni.framework.mucp.probe.ProbeVerdict;
import com.omni.framework.mucp.resolver.EndpointFacts;
import com.omni.framework.mucp.resolver.EndpointResolver;
import com.omni.framework.mucp.resolver.IntegrityVerifier;
import com.omni.framework.mucp.spec.EndpointSpec;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * 默认建连编排：把 {@link MucpConfig} 的目录、探测引擎、驱动注册表与凭证库
 * 接进 {@link AbstractConnectionBuilder} 的六阶段骨架。
 *
 * <p>换某一步（加缓存、换探测策略、接审计）继承本类覆写对应阶段方法；
 * 从头编排则直接继承 {@link AbstractConnectionBuilder}。</p>
 *
 * <p>本类不持有流程顺序，也不做类加载：LOAD 只查表确认驱动实例，底层驱动类由
 * {@link MucpDriver#getConnection} 建连时加载。</p>
 */
public class DefaultConnectionBuilder extends AbstractConnectionBuilder {

    private final MucpConfig config;

    public DefaultConnectionBuilder(MucpConfig config) {
        this.config = config;
    }

    /** 2) RESOLVE：目录来自配置，解析仍是纯函数。 */
    @Override
    protected EndpointFacts resolve(EndpointSpec spec) throws MucpException {
        return EndpointResolver.resolve(spec, config.getCatalog());
    }

    /** 3) PROBE：探测器由配置持有，结论以对象返回。 */
    @Override
    protected ProbeVerdict probe(EndpointFacts facts) throws MucpException {
        return config.probeEngine().probe(ProbeRequest.of(facts, config.runtime()));
    }

    /** 3') SETTLE：改判规则只在 {@link EndpointFacts#merge}，这里只落点。 */
    @Override
    protected EndpointFacts settle(EndpointFacts facts, ProbeVerdict verdict) {
        return facts.merge(verdict, config.getCatalog());
    }

    /** 4) VERIFY：描述符存在 + 签名校验（供应链，不是类加载）。 */
    @Override
    protected DriverDescriptor verify(EndpointFacts facts) throws MucpException {
        String driverId = facts.getDriverId();
        DriverDescriptor descriptor = config.driverRegistry().descriptor(driverId);
        if (descriptor == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动未注册: " + driverId);
        }
        IntegrityVerifier.verify(descriptor, config.runtime().getSigningSecret());
        return descriptor;
    }

    /**
     * 5) LOAD：只确认运行期驱动实例存在。
     *
     * <p>不调 {@code loadDriver}、不调 {@code driver.load()}：底层驱动类由驱动建连时加载。</p>
     */
    @Override
    protected MucpDriver lookupDriver(DriverDescriptor descriptor) throws MucpException {
        MucpDriver driver = MucpDriverManager.driver(descriptor.getId());
        if (driver == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动实例不可用: " + descriptor.getId());
        }
        return driver;
    }

    /** 6) CONNECT：T3 编码 + 探测快照 → 凭证 → 驱动建连。 */
    @Override
    protected MucpConnection connect(EndpointFacts facts, ProbeVerdict verdict, MucpDriver driver)
            throws MucpException {
        return driver.getConnection(encode(facts, verdict), credential(facts));
    }

    /** T3：事实 → URL 的唯一编码点（含三个只读快照）。 */
    private MucpUrl encode(EndpointFacts facts, ProbeVerdict verdict) {
        return ProbeReport.apply(facts.toUrl(), verdict);
    }

    /** 凭证引用 → 凭证；明文拒绝规则在凭证库。 */
    private Credential credential(EndpointFacts facts) throws MucpException {
        return config.credentialVault().resolve(facts.getCredentialRef());
    }
}
