package com.omni.framework.mucp.driver;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.connector.MucpConnection;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.url.MucpUrl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MUCP 驱动管理器：JDBC {@code DriverManager} 的对应物，全静态、不持有任何配置。
 *
 * <p>只做三件事：
 * <ol>
 *   <li>{@link #registerDriver(MucpDriver)}：登记驱动实例（注册表构建时调用）；</li>
 *   <li>{@link #loadDriver(String)}：按 id 或类名取驱动，未登记则 {@code Class.forName} 后登记，
 *       之后永远复用同一个实例（外部按类名兜底加载用；建连流程只查表，不调它）；</li>
 *   <li>{@link #getConnection(MucpUrl, Credential)}：只收 URL + 认证信息，交给驱动一步建连
 *       （手上已有驱动的编排层直接调 {@link MucpDriver#getConnection}，不必二次查表）。</li>
 * </ol>
 *
 * <p>驱动从哪来、怎么配置、签名怎么校验，都是驱动注册表与配置转换的职责；
 * 本类只管"id → 驱动实例"这张全局表，不解析目录、不碰凭证、不做校验。</p>
 */
public final class MucpDriverManager {

    private static final Logger LOG = LoggerFactory.getLogger(MucpDriverManager.class);

    /** 全局驱动表：id → 驱动实例。 */
    private static final Map<String, MucpDriver> BY_ID = new ConcurrentHashMap<String, MucpDriver>();
    /** 类名 → id，供按类名加载与复用。 */
    private static final Map<String, String> ID_BY_CLASS = new ConcurrentHashMap<String, String>();

    private MucpDriverManager() {
    }

    /** 注册驱动：幂等，同一 id 重复注册以最后的实例为准。 */
    public static void registerDriver(MucpDriver driver) throws MucpException {
        if (driver == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, "驱动实例不能为空");
        }
        String id = driver.id();
        if (id == null || id.trim().isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动未声明 id: " + driver.getClass().getName());
        }
        String key = id.trim();
        MucpDriver existing = BY_ID.get(key);
        if (existing != null && existing.getClass() != driver.getClass()) {
            LOG.info("driver replaced id={} old={} new={}", key,
                    existing.getClass().getName(), driver.getClass().getName());
        }
        BY_ID.put(key, driver);
        ID_BY_CLASS.put(driver.getClass().getName(), key);
    }

    /** 注销驱动：只有表里还是同一个实例时才移除，避免误删别人注册的实现。 */
    public static void deregisterDriver(MucpDriver driver) {
        if (driver == null) {
            return;
        }
        BY_ID.remove(driver.id(), driver);
        ID_BY_CLASS.remove(driver.getClass().getName(), driver.id());
    }

    /** 取已登记的驱动：按 id 或类名，都没有返回 null。 */
    public static MucpDriver driver(String idOrClassName) {
        if (idOrClassName == null || idOrClassName.trim().isEmpty()) {
            return null;
        }
        String ref = idOrClassName.trim();
        MucpDriver driver = BY_ID.get(ref);
        if (driver != null) {
            return driver;
        }
        String id = ID_BY_CLASS.get(ref);
        return id == null ? null : BY_ID.get(id);
    }

    /**
     * 加载驱动：已登记的直接复用；否则 {@code Class.forName} + 实例化 + 登记。
     *
     * <p>这是"按类名拿驱动类"的兜底入口，通常是配置侧/工具侧调用。七阶段里的 LOAD
     * 不走这里——它只查表确认实例存在；底层驱动类的加载由驱动建连时自己完成。</p>
     */
    public static MucpDriver loadDriver(String idOrClassName) throws MucpException {
        MucpDriver registered = driver(idOrClassName);
        if (registered != null) {
            return registered;
        }
        String className = idOrClassName == null ? null : idOrClassName.trim();
        if (className == null || className.isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, "驱动 id 或类名不能为空");
        }
        try {
            Class<?> clazz = Class.forName(className, true,
                    Thread.currentThread().getContextClassLoader());
            if (!MucpDriver.class.isAssignableFrom(clazz)) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "驱动类未实现 MucpDriver: " + className);
            }
            MucpDriver driver = (MucpDriver) clazz.getDeclaredConstructor().newInstance();
            registerDriver(driver);
            LOG.info("driver loaded id={} className={}", driver.id(), className);
            return driver;
        } catch (MucpException e) {
            throw e;
        } catch (Exception e) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动加载失败: " + className, e);
        }
    }

    /**
     * 获取连接：URL 决定用哪个驱动，认证信息由上层给出；返回的是构造完整的活连接。
     *
     * <p>驱动未登记时直接报错——"用哪个驱动"是解析/探测阶段的结论，不在建连时猜。</p>
     */
    public static MucpConnection getConnection(MucpUrl url, Credential credential) throws MucpException {
        if (url == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, "url 不能为空");
        }
        String driverId = url.getDriverId();
        if (driverId == null || driverId.trim().isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "url 未解析出驱动，请先经过解析与探测: " + url.getRaw());
        }
        MucpDriver driver = BY_ID.get(driverId.trim());
        if (driver == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动未注册: " + driverId + "（先 registerDriver 或 loadDriver）");
        }
        MucpConnection connection = driver.getConnection(url, credential);
        LOG.info("connection established connector={} system={} driver={} id={}",
                url.getConnectorId(), url.getSystemType(), driverId, connection.id());
        return connection;
    }
}
