package com.omni.framework.mucp.driver;

import com.omni.framework.mucp.RuntimeConfig;
import com.omni.framework.mucp.connector.MucpConnector;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.resolver.ConnectorRegistry;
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

/**
 * 默认驱动注册表：内置兜底 + 配置驱动按来源加载。
 *
 * <p>安全约束：download 来源必须先通过 SHA-256 + HMAC 校验才允许反射实例化；
 * 校验失败抛 MUCP_CONNECTOR_INTEGRITY_FAILED，绝不加载外部代码。</p>
 */
public class DefaultDriverRegistry implements DriverRegistry {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultDriverRegistry.class);
    /** 唯一真相：驱动身份 className@version → 描述符。同一系统类型可容纳多个身份。 */
    private final Map<String, DriverDescriptor> descriptors = new LinkedHashMap<String, DriverDescriptor>();
    /** 兼容索引：配置侧的逻辑 id → 当前最优描述符（一个 id 可对应多个版本）。 */
    private final Map<String, DriverDescriptor> byId = new LinkedHashMap<String, DriverDescriptor>();
    private final List<URLClassLoader> externalLoaders = new ArrayList<URLClassLoader>();

    public DefaultDriverRegistry(RuntimeConfig config, ConnectorRegistry builtinRegistry) {
        for (MucpConnector connector : builtinRegistry.all()) {
            register(DriverDescriptor.builtin(connector));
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
            DriverDescriptor existing = byId.get(driverConfig.getId());
            if (existing == null || existing.getConnector() == null) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "内置驱动不存在: " + driverConfig.getId());
            }
            DriverDescriptor override = new DriverDescriptor(driverConfig, existing.getConnector());
            register(override);
            LOG.info("driver builtin override id={} version={} priority={}",
                    override.getId(), override.getVersion(), override.getPriority());
            return;
        }
        if ("classpath".equals(source)) {
            MucpConnector connector = instantiate(Class.forName(driverConfig.getClassName()));
            register(new DriverDescriptor(driverConfig, connector));
            LOG.info("driver loaded from classpath id={} className={} version={}",
                    driverConfig.getId(), driverConfig.getClassName(), driverConfig.getVersion());
            return;
        }
        if ("download".equals(source)) {
            verify(config, driverConfig);
            Class<?> clazz = loadFromDownload(driverConfig);
            MucpConnector connector = instantiate(clazz);
            register(new DriverDescriptor(driverConfig, connector));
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

    /**
     * 下载来源的两道校验各司其职：
     * 1) signature = HMAC-SHA256(驱动描述字段)，用签名密钥防篡改（本方法）；
     * 2) sha256 = 下载 jar 字节的摘要，在 loadFromDownload 中校验。
     * 二者不可混用；描述本身由签名完整覆盖，无需再做一次摘要。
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
        // JDBC 4 驱动可由 ServiceLoader 自动注册；显式声明 jdbcDriver 可兼容旧驱动与非 MySQL 数据源。
        String jdbcDriver = driverConfig.getJdbcDriver();
        if (jdbcDriver != null && !jdbcDriver.trim().isEmpty()) {
            Class.forName(jdbcDriver.trim());
        }
        String username = driverConfig.getUsername();
        Connection connection = username == null
                ? DriverManager.getConnection(jdbcUrl)
                : DriverManager.getConnection(jdbcUrl, username, driverConfig.getPassword() == null ? "" : driverConfig.getPassword());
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
                    row.setSystemTypes(split(rs.getString("system_types")));
                    row.setProtocols(split(rs.getString("protocols")));
                    int p = rs.getInt("priority");
                    row.setPriority(rs.wasNull() ? 0 : p);
                    row.setAuthStrategy(rs.getString("auth_strategy"));
                    MucpConnector connector = instantiate(Class.forName(row.getClassName()));
                    register(new DriverDescriptor(row, connector));
                    LOG.info("driver loaded from database id={} className={} version={}",
                            row.getId(), row.getClassName(), row.getVersion());
                }
            } finally {
                statement.close();
            }
        } finally {
            connection.close();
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

    private MucpConnector instantiate(Class<?> clazz) throws MucpException {
        if (!MucpConnector.class.isAssignableFrom(clazz)) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动类未实现 MucpConnector: " + clazz.getName());
        }
        try {
            return (MucpConnector) clazz.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动类实例化失败: " + clazz.getName(), e);
        }
    }

    @Override
    public void register(DriverDescriptor descriptor) {
        String key = descriptor.key();
        DriverDescriptor previous = descriptors.put(key, descriptor);
        if (previous != null && !previous.getId().equals(descriptor.getId())) {
            // 同名 key 被不同 id 复用时，旧 id 索引需要失效，避免残留指向旧描述符
            if (byId.get(previous.getId()) == previous) {
                byId.remove(previous.getId());
            }
        }
        // 一个 id 可对应多个 className@version；同一身份重新声明直接覆盖，
        // 不同身份之间才按优先级择优选举。
        DriverDescriptor current = byId.get(descriptor.getId());
        if (current == null || current.key().equals(key)
                || descriptor.selectionScore() > current.selectionScore()) {
            byId.put(descriptor.getId(), descriptor);
        }
    }

    @Override
    public MucpConnector get(String id) {
        DriverDescriptor descriptor = descriptor(id);
        return descriptor == null ? null : descriptor.getConnector();
    }

    /** 按驱动物理身份 className@version 精确取连接器。 */
    @Override
    public MucpConnector getByKey(String key) {
        DriverDescriptor descriptor = descriptorByKey(key);
        return descriptor == null ? null : descriptor.getConnector();
    }

    @Override
    public Collection<MucpConnector> all() {
        List<MucpConnector> result = new ArrayList<MucpConnector>();
        for (DriverDescriptor descriptor : sortedDescriptors()) {
            if (descriptor.getConnector() != null && !result.contains(descriptor.getConnector())) {
                result.add(descriptor.getConnector());
            }
        }
        return result;
    }

    @Override
    public Collection<MucpConnector> findBySystemType(String systemType) {
        List<MucpConnector> result = new ArrayList<MucpConnector>();
        for (DriverDescriptor descriptor : sortedDescriptors()) {
            if (descriptor.getConnector() != null && descriptor.getSystemTypes().contains(systemType)
                    && !result.contains(descriptor.getConnector())) {
                result.add(descriptor.getConnector());
            }
        }
        return result;
    }

    @Override
    public Collection<MucpConnector> findByProtocol(String protocol) {
        List<MucpConnector> result = new ArrayList<MucpConnector>();
        for (DriverDescriptor descriptor : sortedDescriptors()) {
            if (descriptor.getConnector() != null && descriptor.getProtocols().contains(protocol)
                    && !result.contains(descriptor.getConnector())) {
                result.add(descriptor.getConnector());
            }
        }
        return result;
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
    public Collection<DriverDescriptor> descriptorsFor(String systemType) {
        List<DriverDescriptor> result = new ArrayList<DriverDescriptor>();
        for (DriverDescriptor descriptor : sortedDescriptors()) {
            if (descriptor.getSystemTypes().contains(systemType)) {
                result.add(descriptor);
            }
        }
        return result;
    }

    @Override
    public DriverDescriptor best(String systemType) {
        for (DriverDescriptor descriptor : sortedDescriptors()) {
            if (descriptor.getConnector() != null && descriptor.getSystemTypes().contains(systemType)) {
                return descriptor;
            }
        }
        return null;
    }

    @Override
    public String authStrategyFor(String connectorId) {
        DriverDescriptor descriptor = descriptor(connectorId);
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
