package com.omni.framework.mucp;

import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.module.MucpAssembler;
import com.omni.framework.mucp.module.ConnectorModule;
import com.omni.framework.mucp.util.YamlConfigLoader;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 连接器域自动注册：一个类声明身份 + 驱动 + 默认授权，ServiceLoader 发现，
 * 装配时先把连接器并入目录，驱动再绑定——不会出现"驱动在、连接器不在"。
 */
class ModuleAssemblyTest {

    @Test
    void serviceLoaderDiscoversOneModulePerConnectorDomain() {
        List<String> connectors = new ArrayList<String>();
        for (ConnectorModule module : MucpAssembler.modules()) {
            connectors.add(module.connector());
            assertNotNull(module.driver(), module.connector() + " 必须提供驱动");
            assertEquals(module.connector(), module.driver().connectorType(),
                    "模块声明的连接器必须与驱动一致");
        }
        assertEquals(4, connectors.size(), "四类连接器域应有四个模块: " + connectors);
        assertTrue(connectors.contains("database-connector"));
        assertTrue(connectors.contains("web-connector"));
    }

    @Test
    void assemblyDeclaresConnectorIdentityBeforeDriversBind() {
        MucpCatalog empty = new MucpCatalog();
        MucpAssembler.mergeCatalog(empty);

        MucpCatalog.Connector database = empty.connector("database-connector");
        assertNotNull(database, "装配后连接器必须已存在");
        assertEquals("mysql", database.getDefaultSystem(), "默认型号来自域声明");
        // 型号清单是目录数据，代码声明不伪造
        assertTrue(database.getSystems().isEmpty());
    }

    @Test
    void configValidateIsIdempotentWithModules() {
        MucpConfig config = YamlConfigLoader.loadBase("classpath:" + YamlConfigLoader.BUILTIN_CATALOG);
        config.validate();
        config.validate();
        assertEquals(4, config.getCatalog().connectors().size());
    }
}
