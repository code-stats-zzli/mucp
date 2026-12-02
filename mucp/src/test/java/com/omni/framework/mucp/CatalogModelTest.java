package com.omni.framework.mucp;

import com.omni.framework.mucp.catalog.CatalogLoader;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.resolver.EndpointResolver;
import com.omni.framework.mucp.resolver.ResolvedEndpoint;
import com.omni.framework.mucp.util.YamlConfigLoader;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.UnsupportedEncodingException;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1 目录模型：连接器 → 型号 → 版本段 → 驱动类名，上层逐字段覆盖。
 *
 * <p>只验证"选择"这一件事：没有打分、没有优先级，全是逐字段取第一个非空值。</p>
 */
class CatalogModelTest {

    private RuntimeConfig config() {
        return YamlConfigLoader.loadFromClasspath(YamlConfigLoader.BUILTIN_CATALOG);
    }

    @Test
    void builtinCatalogCoversFourConnectors() {
        MucpCatalog catalog = config().getCatalog();
        assertEquals(4, catalog.connectors().size());
        assertNotNull(catalog.connector("web-connector"));
        assertNotNull(catalog.connector("database-connector"));
        assertNotNull(catalog.connector("ssh-connector"));
        assertNotNull(catalog.connector("mail-connector"));

        // 每个连接器都有默认型号，且默认型号真实存在
        for (MucpCatalog.Connector connector : catalog.connectors()) {
            String defaultSystem = catalog.defaultSystem(connector.getId());
            assertNotNull(defaultSystem, connector.getId() + " 必须有默认型号");
            assertNotNull(catalog.system(connector.getId(), defaultSystem),
                    connector.getId() + " 默认型号不存在: " + defaultSystem);
        }

        // Web 默认必须是 HTTP，不是 HTTPS
        MucpCatalog.System webDefault = catalog.system("web-connector",
                catalog.defaultSystem("web-connector"));
        assertEquals("http", webDefault.getProtocol());
        assertEquals(Integer.valueOf(80), webDefault.getPorts().get(0));
        assertEquals("form-cookie", webDefault.getAuth());
    }

    @Test
    void versionBandsExistWhereVersionsMatter() {
        MucpCatalog catalog = config().getCatalog();
        for (MucpCatalog.Connector connector : catalog.connectors()) {
            for (MucpCatalog.System system : connector.getSystems().values()) {
                assertNotNull(system.getProtocol(), connector.getId() + "/" + system.getKey() + " 缺 protocol");
                for (MucpCatalog.Band band : system.getVersions()) {
                    assertNotNull(band.getClassName(), connector.getId() + "/" + system.getKey()
                            + " 版本段 " + band.getRange() + " 缺 class");
                }
                // 数据库必须按版本段给底层 JDBC 驱动类名
                if ("database-connector".equals(connector.getId())) {
                    assertFalse(system.getVersions().isEmpty(),
                            system.getKey() + " 应声明版本段 → 驱动类名");
                }
            }
        }
    }

    @Test
    void driversAreBoundToConnectorsAndUnique() {
        MucpCatalog catalog = config().getCatalog();
        assertEquals(4, catalog.drivers().size());
        for (MucpCatalog.Driver driver : catalog.drivers()) {
            assertNotNull(driver.getConnectorId(), driver.getId() + " 必须声明 connector");
            assertNotNull(catalog.connector(driver.getConnectorId()),
                    driver.getId() + " 绑定了不存在的连接器");
            assertNotNull(catalog.driverByClass(driver.getClassName()));
        }
        // 每个连接器恰好一个默认驱动
        for (MucpCatalog.Connector connector : catalog.connectors()) {
            assertNotNull(catalog.defaultDriver(connector.getId()),
                    connector.getId() + " 没有默认驱动");
        }
    }

    @Test
    void ambiguousPortsAreExcludedFromIndex() {
        MucpCatalog catalog = config().getCatalog();
        // 22 被多个 SSH 型号占用 → 不进索引，靠指纹规则消歧
        assertNull(catalog.portIndex().get(22));
        // 3306 只有 mysql 占用 → 进索引
        assertEquals("mysql", catalog.portIndex().get(3306).getSystemKey());
        assertFalse(catalog.ambiguousPorts().isEmpty());
    }

    @Test
    void minimalEndpointGetsEverythingFromCatalog() {
        RuntimeConfig config = config();
        RuntimeConfig.EndpointConfig endpoint = new RuntimeConfig.EndpointConfig();
        endpoint.setConnector("web-connector");
        endpoint.setSystem("github");
        endpoint.setCredential("vault://test/github");
        config.endpointsForWrite().put("gh", endpoint);
        EndpointResolver.resolveAll(config);

        ResolvedEndpoint resolved = config.resolved("gh");
        assertEquals("web-connector", resolved.getConnectorId());
        assertEquals("github", resolved.getSystemKey());
        assertEquals("https", resolved.getProtocol());
        assertEquals("github.com", resolved.getHost());
        assertEquals(Integer.valueOf(443), resolved.getPort());
        assertEquals("token-header", resolved.getAuth());
        assertEquals("web-driver", resolved.getMucpDriverId());
        assertEquals(ResolvedEndpoint.CATALOG, resolved.getSources().get("host"));
        assertEquals(ResolvedEndpoint.USER, resolved.getSources().get("system"));
    }

    @Test
    void connectorOnlyFallsBackToDefaultSystem() {
        RuntimeConfig config = config();
        RuntimeConfig.EndpointConfig endpoint = new RuntimeConfig.EndpointConfig();
        endpoint.setConnector("database-connector");
        endpoint.setEndpoint("10.0.0.9");
        config.endpointsForWrite().put("db", endpoint);
        EndpointResolver.resolveAll(config);

        ResolvedEndpoint resolved = config.resolved("db");
        assertEquals("mysql", resolved.getSystemKey());
        assertEquals(Integer.valueOf(3306), resolved.getPort());
        assertEquals("com.mysql.cj.jdbc.Driver", resolved.getDriverClassName());
        assertEquals("database-driver", resolved.getMucpDriverId());
        assertEquals(ResolvedEndpoint.CATALOG, resolved.getSources().get("system"));
    }

    @Test
    void versionBandSelectsDriverClass() {
        RuntimeConfig config = config();
        config.endpointsForWrite().put("new", mysqlEndpoint("8.0.36"));
        config.endpointsForWrite().put("old", mysqlEndpoint("5.7.44"));
        EndpointResolver.resolveAll(config);

        assertEquals("com.mysql.cj.jdbc.Driver", config.resolved("new").getDriverClassName());
        assertEquals("com.mysql.jdbc.Driver", config.resolved("old").getDriverClassName());
    }

    @Test
    void explicitFieldWinsAndIsMarkedAsUser() {
        RuntimeConfig config = config();
        RuntimeConfig.EndpointConfig endpoint = mysqlEndpoint(null);
        endpoint.setPort(3399);
        endpoint.setProtocol("mariadb");
        endpoint.setAuth("basic");
        endpoint.setMucpDriver("database-driver");
        config.endpointsForWrite().put("custom", endpoint);
        EndpointResolver.resolveAll(config);

        ResolvedEndpoint resolved = config.resolved("custom");
        assertEquals(Integer.valueOf(3399), resolved.getPort());
        assertEquals("mariadb", resolved.getProtocol());
        assertEquals("basic", resolved.getAuth());
        assertEquals(ResolvedEndpoint.USER, resolved.getSources().get("port"));
        assertEquals(ResolvedEndpoint.USER, resolved.getSources().get("auth"));
    }

    @Test
    void driverMustBelongToRequestedConnector() {
        RuntimeConfig config = config();
        RuntimeConfig.EndpointConfig endpoint = mysqlEndpoint(null);
        endpoint.setMucpDriver("ssh-driver");
        config.endpointsForWrite().put("wrong", endpoint);

        MucpException exception = assertThrows(MucpException.class,
                () -> EndpointResolver.resolveAll(config));
        assertTrue(exception.getMessage().contains("ssh-driver"));
    }

    @Test
    void unsupportedPortIsRejectedWithHint() {
        RuntimeConfig config = config();
        RuntimeConfig.EndpointConfig endpoint = new RuntimeConfig.EndpointConfig();
        endpoint.setEndpoint("10.0.0.7");
        endpoint.setPort(6379);
        config.endpointsForWrite().put("redis", endpoint);

        MucpException exception = assertThrows(MucpException.class,
                () -> EndpointResolver.resolveAll(config));
        assertTrue(exception.getMessage().contains("未支持"));
    }

    @Test
    void urlOnlyEndpointInfersConnectorSystemAndHost() {
        RuntimeConfig config = config();
        RuntimeConfig.EndpointConfig endpoint = new RuntimeConfig.EndpointConfig();
        endpoint.setUrl("jdbc:postgresql://10.0.0.6:5432/app");
        endpoint.setCredential("vault://test/pg");
        config.endpointsForWrite().put("pg", endpoint);
        EndpointResolver.resolveAll(config);

        ResolvedEndpoint resolved = config.resolved("pg");
        assertEquals("database-connector", resolved.getConnectorId());
        assertEquals("postgresql", resolved.getSystemKey());
        assertEquals("10.0.0.6", resolved.getHost());
        assertEquals(Integer.valueOf(5432), resolved.getPort());
        assertEquals("org.postgresql.Driver", resolved.getDriverClassName());
    }

    @Test
    void portOnlyEndpointUsesFingerprintRule() {
        RuntimeConfig config = config();
        RuntimeConfig.EndpointConfig endpoint = new RuntimeConfig.EndpointConfig();
        endpoint.setEndpoint("10.0.0.8");
        endpoint.setPort(22);
        config.endpointsForWrite().put("ssh", endpoint);
        EndpointResolver.resolveAll(config);

        ResolvedEndpoint resolved = config.resolved("ssh");
        assertEquals("ssh-connector", resolved.getConnectorId());
        assertEquals("linux", resolved.getSystemKey());
        assertEquals(ResolvedEndpoint.PROBE, resolved.getSources().get("connector"));
    }

    @Test
    void mailSystemCarriesSendEndpoint() {
        RuntimeConfig config = config();
        RuntimeConfig.EndpointConfig endpoint = new RuntimeConfig.EndpointConfig();
        endpoint.setConnector("mail-connector");
        endpoint.setSystem("mail-163");
        config.endpointsForWrite().put("mail", endpoint);
        EndpointResolver.resolveAll(config);

        ResolvedEndpoint resolved = config.resolved("mail");
        assertEquals("imap.163.com", resolved.getHost());
        assertEquals("imaps", resolved.getProtocol());
        assertEquals("smtp.163.com", resolved.getSendHost());
        assertEquals(Integer.valueOf(465), resolved.getSendPort());
        assertEquals("imap-password", resolved.getAuth());
    }

    @Test
    void overlayOverridesFieldByFieldAndKeepsRest() {
        MucpCatalog base = config().getCatalog();
        int webSystems = base.connector("web-connector").getSystems().size();

        // 上层只改 github 的端口 + 增加一个自定义型号
        CatalogLoader.mergeInto(base, yaml(
                "connectors:\n"
                        + "  web-connector:\n"
                        + "    systems:\n"
                        + "      github:\n"
                        + "        ports: [8443]\n"
                        + "      internal-portal:\n"
                        + "        protocol: http\n"
                        + "        ports: [7001]\n"
                        + "        auth: form-cookie\n"));

        MucpCatalog.System github = base.system("web-connector", "github");
        assertEquals(Integer.valueOf(8443), github.getPorts().get(0));
        assertEquals("https", github.getProtocol(), "未写的字段继承下层");
        assertEquals("github.com", github.getHost(), "未写的字段继承下层");
        assertEquals(webSystems + 1, base.connector("web-connector").getSystems().size(),
                "其他型号必须保留");
        assertNotNull(base.system("web-connector", "internal-portal"));
    }

    @Test
    void overlayCanAddConnectorAndDriver() {
        MucpCatalog base = config().getCatalog();
        CatalogLoader.mergeInto(base, yaml(
                "connectors:\n"
                        + "  mq-connector:\n"
                        + "    default: rabbitmq\n"
                        + "    systems:\n"
                        + "      rabbitmq:\n"
                        + "        protocol: amqp\n"
                        + "        ports: [5672]\n"
                        + "mucpDrivers:\n"
                        + "  - id: mq-driver\n"
                        + "    connector: mq-connector\n"
                        + "    class: com.example.MqDriver\n"
                        + "    default: true\n"));

        base.validate();
        assertNotNull(base.connector("mq-connector"));
        assertEquals("mq-connector", base.driver("mq-driver").getConnectorId());
        assertEquals("mq-driver", base.defaultDriver("mq-connector").getId());
    }

    @Test
    void driverWithoutConnectorFailsValidation() {
        MucpCatalog catalog = config().getCatalog();
        MucpCatalog.Driver driver = new MucpCatalog.Driver();
        driver.setId("orphan");
        driver.setClassName("com.example.OrphanDriver");
        catalog.addDriver(driver);

        MucpException exception = assertThrows(MucpException.class, catalog::validate);
        assertTrue(exception.getMessage().contains("connector"));
    }

    @Test
    void duplicateDriverClassFailsValidation() {
        MucpCatalog catalog = config().getCatalog();
        MucpCatalog.Driver driver = new MucpCatalog.Driver();
        driver.setId("copy-of-web");
        driver.setConnectorId("web-connector");
        driver.setClassName("com.omni.framework.mucp.driver.builtin.BuiltinWebDriver");
        catalog.addDriver(driver);

        MucpException exception = assertThrows(MucpException.class, catalog::validate);
        assertTrue(exception.getMessage().contains("类名重复"));
    }

    private RuntimeConfig.EndpointConfig mysqlEndpoint(String version) {
        RuntimeConfig.EndpointConfig endpoint = new RuntimeConfig.EndpointConfig();
        endpoint.setConnector("database-connector");
        endpoint.setSystem("mysql");
        endpoint.setVersion(version);
        endpoint.setEndpoint("10.0.0.5");
        endpoint.setCredential("vault://test/mysql");
        return endpoint;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> yaml(String text) {
        try {
            return (Map<String, Object>) new org.yaml.snakeyaml.Yaml()
                    .load(new ByteArrayInputStream(text.getBytes("UTF-8")));
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }
}
