package com.omni.framework.mucp;

import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.probe.ProbeVerdict;
import com.omni.framework.mucp.resolver.EndpointFacts;
import com.omni.framework.mucp.resolver.EndpointResolver;
import com.omni.framework.mucp.spec.EndpointSpec;
import com.omni.framework.mucp.util.YamlConfigLoader;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 探测合并规则：置信度门槛、用户显式优先、型号必须能在目录中查到。
 *
 * <p>规则只在 {@link EndpointFacts#merge} 一处，三个用例对应三条分支。</p>
 */
class EndpointFactsMergeTest {

    private MucpCatalog catalog() {
        return YamlConfigLoader.loadBase("classpath:" + YamlConfigLoader.BUILTIN_CATALOG).getCatalog();
    }

    private EndpointFacts facts(String url) {
        return EndpointResolver.resolve(EndpointSpec.of("t", url), catalog());
    }

    private ProbeVerdict verdict(String connector, String system, int confidence) {
        ProbeVerdict verdict = new ProbeVerdict("test-probe", connector, system, "https", confidence);
        verdict.setVersion(null);
        return verdict;
    }

    @Test
    void highConfidenceProbeReassignsConnector() {
        // 3306 被端口索引判成 mysql；探测抓到了真实证据，改判到 web-connector
        EndpointFacts facts = facts("10.0.0.5:3306");
        assertEquals("database-connector", facts.getConnectorId());

        EndpointFacts merged = facts.merge(verdict("web-connector", "github", 90), catalog());
        assertEquals("web-connector", merged.getConnectorId());
        assertEquals("github", merged.getSystemKey());
        assertEquals("web-driver", merged.getDriverId());
        assertEquals(EndpointFacts.PROBE, merged.getSources().get("connector"));
        assertEquals(EndpointFacts.PROBE, merged.getSources().get("system"));
        // 派生字段跟着归属走：首页协议从 https 重新生成，不再保留旧的 jdbc 语义
        assertEquals("https://10.0.0.5:3306", merged.getHomeUrl());
    }

    @Test
    void mediumConfidenceOnlyPatchesVersion() {
        // 50 不到改判门槛：连接器/型号保持解析结果，只补版本
        EndpointFacts facts = facts("10.0.0.5:3306");
        ProbeVerdict weak = verdict("web-connector", "github", 50);
        weak.setVersion("8.0.36");

        EndpointFacts merged = facts.merge(weak, catalog());
        assertEquals("database-connector", merged.getConnectorId());
        assertEquals("mysql", merged.getSystemKey());
        assertEquals("8.0.36", merged.getVersion());
        assertEquals("com.mysql.cj.jdbc.Driver", merged.getDriverClassName());
    }

    @Test
    void explicitConnectorIsNeverOverridden() {
        EndpointFacts facts = facts("mucp:github//github.com:443?connector=web-connector");
        assertEquals(EndpointFacts.USER, facts.getSources().get("connector"));

        EndpointFacts merged = facts.merge(verdict("ssh-connector", "linux", 99), catalog());
        assertEquals("web-connector", merged.getConnectorId());
        assertEquals("github", merged.getSystemKey());
        assertEquals("web-driver", merged.getDriverId());
    }

    @Test
    void unknownSystemFromProbeIsIgnored() {
        // 探测器自报的型号不在目录里：视为"不表态"，不能把 github 降级成连接器默认型号
        EndpointFacts facts = facts("mucp:github//github.com:443");
        EndpointFacts merged = facts.merge(verdict("web-connector", "web", 95), catalog());
        assertEquals("github", merged.getSystemKey());
    }
}
