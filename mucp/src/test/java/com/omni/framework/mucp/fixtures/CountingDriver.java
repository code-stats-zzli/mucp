package com.omni.framework.mucp.fixtures;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.catalog.MucpDriverBinding;
import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.driver.support.AbstractDriver;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;

/**
 * 计数驱动：用来验证"类加载只发生在建连时"。
 *
 * <p>{@link #loadCallsAtConnect} 记录进入 {@code openConnection} 那一刻已发生的加载次数：
 * 编排层若提前调过 {@code load()}，这里会是 2 而不是 1。</p>
 */
@MucpDriverBinding(id = CountingDriver.ID, connector = "web-connector")
public class CountingDriver extends AbstractDriver {

    public static final String ID = "counting-driver";

    /** 累计 load() 调用次数（含缓存命中，用于发现重复调用）。 */
    public static volatile int loadCalls;
    /** 建连入口处看到的 load() 次数。 */
    public static volatile int loadCallsAtConnect = -1;

    public static void reset() {
        loadCalls = 0;
        loadCallsAtConnect = -1;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String connectorType() {
        return "web-connector";
    }

    @Override
    public Class<?> load() throws MucpException {
        loadCalls++;
        return super.load();
    }

    @Override
    protected String defaultDriverClass() {
        return "java.net.HttpURLConnection";
    }

    @Override
    protected MucpConnection openConnection(Class<?> driverClass, MucpUrl url, Credential credential) {
        loadCallsAtConnect = loadCalls;
        return connection(url, "counting-handle");
    }

    @Override
    protected void closeNative(Object handle) {
    }
}
