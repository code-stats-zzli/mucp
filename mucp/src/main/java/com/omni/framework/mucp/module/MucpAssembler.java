package com.omni.framework.mucp.module;

import com.omni.framework.mucp.catalog.MucpCatalog;

import java.util.ServiceLoader;

/**
 * 装配器：把各 {@link ConnectorModule} 声明的连接器域并入目录。
 *
 * <p>装配只发生在启动期一次（ASSEMBLE）：目录与驱动表装配完成后即只读，运行期不再注册。
 * 顺序上先并入连接器身份，再由驱动注册表扫描模块取驱动，最后统一校验，
 * 因此不会出现"驱动注册了但连接器不存在"。</p>
 */
public final class MucpAssembler {

    private MucpAssembler() {
    }

    /** ServiceLoader 发现全部连接器域；发现失败即启动失败，不做静默降级。 */
    public static Iterable<ConnectorModule> modules() {
        return ServiceLoader.load(ConnectorModule.class);
    }

    /** 把"连接器身份 + 默认型号"并入目录：只补缺失项，不覆盖已有型号数据。 */
    public static void mergeCatalog(MucpCatalog catalog) {
        if (catalog == null) {
            return;
        }
        MucpCatalog overlay = new MucpCatalog();
        for (ConnectorModule module : modules()) {
            MucpCatalog.Connector shell = new MucpCatalog.Connector();
            shell.setId(module.connector());
            shell.setDefaultSystem(module.defaultSystem());
            // 来源由目录决定，代码声明不抢这个字段
            shell.setSource(null);
            overlay.addConnector(shell);
        }
        catalog.merge(overlay);
    }
}
