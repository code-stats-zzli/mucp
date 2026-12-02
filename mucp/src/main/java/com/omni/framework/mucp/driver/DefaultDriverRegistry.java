package com.omni.framework.mucp.driver;

import com.omni.framework.mucp.RuntimeConfig;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.util.Hashes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

/**
 * 默认驱动注册表：内置兜底（ServiceLoader&lt;MucpDriver&gt;）+ 配置驱动按来源加载。
 *
 * <p>安全约束：download 来源必须先通过 SHA-256 + HMAC 校验才允许反射实例化；
 * 校验失败抛 MUCP_CONNECTOR_INTEGRITY_FAILED，绝不加载外部代码。</p>
 */
public class DefaultDriverRegistry implements DriverRegistry {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultDriverRegistry.class);
    /** 唯一真相：className@version → 描述符。 */
    private final Map<String, DriverDescriptor> descriptors = new LinkedHashMap<String, DriverDescriptor>();
    /** 兼容索引：逻辑 id → 当前最优描述符。 */
    private final Map<String, DriverDescriptor> byId = new LinkedHashMap<String, DriverDescriptor>();
    private final List<URLClassLoader> externalLoaders = new ArrayList<URLClassLoader>();

    public DefaultDriverRegistry(RuntimeConfig config) {
        // 内置驱动通过 ServiceLoader 发现；新增驱动只需实现 MucpDriver 并登记 services 文件
        for (MucpDriver driver : ServiceLoader.load(MucpDriver.class)) {
            register(DriverDescriptor.builtin(driver));
        }
        for (RuntimeConfig.DriverConfig driverConfig : config.getDrivers().values()) {
            if (!driverConfig.isEnabled()) {
                LOG.info("driver disabled id={}", driverConfig.getId());
                continue;
            }
            try {
                loadConfigured(config, driverConfig);
            } catch (MucpException e) {
                throw e;
            } catch (Exception e) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "驱动加载失败: " + driverConfig.getId(), e);
            }
        }
    }

    private void loadConfigured(RuntimeConfig config, RuntimeConfig.DriverConfig driverConfig) throws Exception {
        String source = driverConfig.getSource() == null ? "builtin" : driverConfig.getSource().toLowerCase();
        if ("builtin".equals(source)) {
            DriverDescriptor existing = driverConfig.getClassName() == null
                    ? byId.get(driverConfig.getId())
                    : descriptors.get(driverConfig.getClassName() + "@"
                            + (driverConfig.getVersion() == null ? "1.0.0" : driverConfig.getVersion()));
            if (existing == null || existing.getDriver() == null) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "内置驱动不存在: " + driverConfig.getId());
            }
            RuntimeConfig.DriverConfig merged = mergeForOverride(driverConfig, existing);
            configureDriver(existing.getDriver(), merged);
            register(new DriverDescriptor(merged, existing.getDriver()));
            LOG.info("driver builtin override id={} connectorType={} version={} priority={}",
                    driverConfig.getId(), merged.getConnectorType(), merged.getVersion(), merged.getPriority());
            return;
        }
        if ("classpath".equals(source)) {
            MucpDriver driver = instantiate(Class.forName(driverConfig.getClassName()));
            configureDriver(driver, driverConfig);
            register(new DriverDescriptor(driverConfig, driver));
            LOG.info("driver loaded from classpath id={} className={} connectorType={} version={}",
                    driverConfig.getId(), driverConfig.getClassName(), driverConfig.getConnectorType(),
                    driverConfig.getVersion());
            return;
        }
        if ("download".equals(source)) {
            verify(config, driverConfig);
            Class<?> clazz = loadFromDownload(driverConfig);
            MucpDriver driver = instantiate(clazz);
            configureDriver(driver, driverConfig);
            register(new DriverDescriptor(driverConfig, driver));
            LOG.info("driver loaded from download id={} location={} version={}",
                    driverConfig.getId(), driverConfig.getLocation(), driverConfig.getVersion());
            return;
        }
        if ("database".equals(source)) {
            loadFromDatabase(config, driverConfig);
            return;
        }
        throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                "未知驱动来源: " + source + "（支持 builtin/classpath/download/database）");
    }

    /** 把驱动自身配置注入驱动实例；只有 AbstractDriver 实现 configure，其余忽略。 */
    private void configureDriver(MucpDriver driver, RuntimeConfig.DriverConfig config) {
        if (driver == null || config == null) {
            return;
        }
        try {
            driver.configure(config);
        } catch (RuntimeException e) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动配置注入失败: " + config.getId(), e);
        }
    }

    /** builtin 覆盖时保留内置驱动的 connectorType / systemTypes / protocols，除非配置显式给出。 */
    private RuntimeConfig.DriverConfig mergeForOverride(RuntimeConfig.DriverConfig config, DriverDescriptor existing) {
        RuntimeConfig.DriverConfig merged = new RuntimeConfig.DriverConfig();
        merged.setId(config.getId());
        merged.setClassName(config.getClassName() == null ? existing.getClassName() : config.getClassName());
        merged.setVersion(config.getVersion() == null ? existing.getVersion() : config.getVersion());
        merged.setDriverClass(config.getDriverClass() == null ? existing.getDriverClass() : config.getDriverClass());
        merged.setDatabaseType(config.getDatabaseType() == null ? existing.getDatabaseType() : config.getDatabaseType());
        merged.setSource("builtin");
        merged.setConnectorType(config.getConnectorType() == null
                ? existing.getConnectorType() : config.getConnectorType());
        merged.setSystemTypes(config.getSystemTypes().isEmpty()
                ? existing.getSystemTypes() : config.getSystemTypes());
        merged.setProtocols(config.getProtocols().isEmpty()
                ? existing.getProtocols() : config.getProtocols());
        merged.setPriority(config.getPriority());
        merged.setAuthStrategy(config.getAuthStrategy() == null
                ? existing.getAuthStrategy() : config.getAuthStrategy());
        merged.setOptions(config.getOptions().isEmpty() ? existing.getOptions() : config.getOptions());
        return merged;
    }

    /**
     * 下载来源的两道校验：
     * 1) signature = HMAC-SHA256(驱动描述字段)，防描述被篡改；
     * 2) sha256 = 下载 jar 字节摘要，在 loadFromDownload 中校验。
     */
    private void verify(RuntimeConfig config, RuntimeConfig.DriverConfig driverConfig) throws MucpException {
        DriverDescriptor descriptor = new DriverDescriptor(driverConfig, null);
        String payload = descriptor.signedContent();
        if (driverConfig.getSha256() == null || driverConfig.getSignature() == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED,
                    "download 驱动必须声明 sha256（jar 摘要）与 signature（描述签名）: " + driverConfig.getId());
        }
        if (!Hashes.secureEquals(Hashes.hmacSha256(payload, config.getSigningSecret()), driverConfig.getSignature())) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED,
                    "驱动描述签名校验失败: " + driverConfig.getId());
        }
    }

    private Class<?> loadFromDownload(RuntimeConfig.DriverConfig driverConfig) throws Exception {
        String location = driverConfig.getLocation();
        if (location == null || location.trim().isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "download 驱动缺少 location: " + driverConfig.getId());
        }
        File temp = File.createTempFile("mucp-driver-" + driverConfig.getId() + "-", ".jar");
        temp.deleteOnExit();
        byte[] bytes = readBytes(new URL(location).openStream());
        if (!Hashes.secureEquals(Hashes.sha256(bytes), driverConfig.getSha256())) {
            if (!temp.delete()) {
                temp.deleteOnExit();
            }
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED,
                    "下载驱动包 SHA-256 校验失败: " + driverConfig.getId());
        }
        FileOutputStream out = new FileOutputStream(temp);
        try {
            out.write(bytes);
        } finally {
            out.close();
        }
        URLClassLoader loader = new URLClassLoader(new URL[]{temp.toURI().toURL()},
                Thread.currentThread().getContextClassLoader());
        externalLoaders.add(loader);
        return Class.forName(driverConfig.getClassName(), true, loader);
    }

    private void loadFromDatabase(RuntimeConfig config, RuntimeConfig.DriverConfig driverConfig) throws Exception {
        String jdbcUrl = driverConfig.getLocation();
        String sql = driverConfig.getQuery();
        if (jdbcUrl == null || sql == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "database 驱动需要 location(jdbcUrl) 与 query: " + driverConfig.getId());
        }
        String jdbcDriver = driverConfig.getJdbcDriver();
        if (jdbcDriver != null && !jdbcDriver.trim().isEmpty()) {
            Class.forName(jdbcDriver.trim());
        }
        String username = driverConfig.getUsername();
        Connection connection = username == null
                ? DriverManager.getConnection(jdbcUrl)
                : DriverManager.getConnection(jdbcUrl, username,
                        driverConfig.getPassword() == null ? "" : driverConfig.getPassword());
        try {
            Statement statement = connection.createStatement();
            try {
                ResultSet rs = statement.executeQuery(sql);
                while (rs.next()) {
                    RuntimeConfig.DriverConfig row = new RuntimeConfig.DriverConfig();
                    row.setId(rs.getString("id"));
                    row.setClassName(rs.getString("class_name"));
                    row.setVersion(rs.getString("version"));
                    row.setSource("database");
                    row.setConnectorType(column(rs, "connector_type"));
                    row.setSystemTypes(split(column(rs, "system_types")));
                    row.setProtocols(split(column(rs, "protocols")));
                    int p = rs.getInt("priority");
                    row.setPriority(rs.wasNull() ? 0 : p);
                    row.setAuthStrategy(column(rs, "auth_strategy"));
                    row.setDriverClass(column(rs, "driver_class"));
                    row.setDatabaseType(column(rs, "database_type"));
                    MucpDriver driver = instantiate(Class.forName(row.getClassName()));
                    configureDriver(driver, row);
                    register(new DriverDescriptor(row, driver));
                    LOG.info("driver loaded from database id={} className={} connectorType={} version={}",
                            row.getId(), row.getClassName(), row.getConnectorType(), row.getVersion());
                }
            } finally {
                statement.close();
            }
        } finally {
            connection.close();
        }
    }

    private static String column(ResultSet rs, String name) {
        try {
            return rs.getString(name);
        } catch (java.sql.SQLException e) {
            return null;
        }
    }

    private static byte[] readBytes(InputStream in) throws Exception {
        try {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    private static List<String> split(String value) {
        List<String> result = new ArrayList<String>();
        if (value == null || value.trim().isEmpty()) {
            return result;
        }
        for (String part : value.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return result;
    }

    private MucpDriver instantiate(Class<?> clazz) throws MucpException {
        if (!MucpDriver.class.isAssignableFrom(clazz)) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动类未实现 MucpDriver: " + clazz.getName());
        }
        try {
            return (MucpDriver) clazz.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动类实例化失败: " + clazz.getName(), e);
        }
    }

    @Override
    public void register(DriverDescriptor descriptor) {
        if (descriptor.getKey() == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, "驱动 className 不能为空");
        }
        String key = descriptor.key();
        DriverDescriptor previous = descriptors.put(key, descriptor);
        if (previous != null && !eq(previous.getId(), descriptor.getId()) && byId.get(previous.getId()) == previous) {
            byId.remove(previous.getId());
        }
        DriverDescriptor current = byId.get(descriptor.getId());
        if (current == null || current.key().equals(key)
                || descriptor.selectionScore() > current.selectionScore()) {
            byId.put(descriptor.getId(), descriptor);
        }
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    @Override
    public MucpDriver get(String id) {
        DriverDescriptor descriptor = descriptor(id);
        return descriptor == null ? null : descriptor.getDriver();
    }

    @Override
    public MucpDriver getByKey(String key) {
        DriverDescriptor descriptor = descriptorByKey(key);
        return descriptor == null ? null : descriptor.getDriver();
    }

    @Override
    public MucpDriver resolveDriver(String ref) {
        DriverDescriptor descriptor = resolve(ref);
        return descriptor == null ? null : descriptor.getDriver();
    }

    @Override
    public Collection<DriverDescriptor> descriptors() {
        return Collections.unmodifiableCollection(new ArrayList<DriverDescriptor>(descriptors.values()));
    }

    @Override
    public DriverDescriptor descriptor(String id) {
        return id == null ? null : byId.get(id);
    }

    @Override
    public DriverDescriptor descriptorByKey(String key) {
        return key == null ? null : descriptors.get(key);
    }

    @Override
    public DriverDescriptor resolve(String ref) {
        if (ref == null || ref.trim().isEmpty()) {
            return null;
        }
        String value = ref.trim();
        DriverDescriptor byKey = descriptors.get(value);
        if (byKey != null) {
            return byKey;
        }
        return byId.get(value);
    }

    @Override
    public Collection<DriverDescriptor> descriptorsForConnector(String connectorType) {
        List<DriverDescriptor> result = new ArrayList<DriverDescriptor>();
        for (DriverDescriptor descriptor : sortedDescriptors()) {
            if (eq(descriptor.getConnectorType(), connectorType)) {
                result.add(descriptor);
            }
        }
        return result;
    }

    @Override
    public Collection<DriverDescriptor> descriptorsForSystemType(String systemType) {
        List<DriverDescriptor> result = new ArrayList<DriverDescriptor>();
        for (DriverDescriptor descriptor : sortedDescriptors()) {
            if (descriptor.getSystemTypes().contains(systemType)) {
                result.add(descriptor);
            }
        }
        return result;
    }

    @Override
    public DriverDescriptor bestForConnector(String connectorType) {
        for (DriverDescriptor descriptor : sortedDescriptors()) {
            if (eq(descriptor.getConnectorType(), connectorType)) {
                return descriptor;
            }
        }
        return null;
    }

    @Override
    public DriverDescriptor bestForSystemType(String systemType) {
        for (DriverDescriptor descriptor : sortedDescriptors()) {
            if (descriptor.getSystemTypes().contains(systemType)) {
                return descriptor;
            }
        }
        return null;
    }

    @Override
    public String authStrategyFor(String driverRef) {
        DriverDescriptor descriptor = resolve(driverRef);
        return descriptor == null ? null : descriptor.getAuthStrategy();
    }

    private List<DriverDescriptor> sortedDescriptors() {
        List<DriverDescriptor> list = new ArrayList<DriverDescriptor>(descriptors.values());
        Collections.sort(list, new Comparator<DriverDescriptor>() {
            @Override
            public int compare(DriverDescriptor a, DriverDescriptor b) {
                int byScore = Integer.compare(b.selectionScore(), a.selectionScore());
                if (byScore != 0) {
                    return byScore;
                }
                return b.getVersion().compareTo(a.getVersion());
            }
        });
        return list;
    }

    /** 关闭外部类加载器，供 Runtime 关闭时调用。 */
    public void close() {
        for (URLClassLoader loader : externalLoaders) {
            try {
                loader.close();
            } catch (java.io.IOException ignored) {
                // 幂等关闭
            }
        }
        externalLoaders.clear();
    }
}
