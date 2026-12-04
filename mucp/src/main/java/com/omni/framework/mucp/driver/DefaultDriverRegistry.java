package com.omni.framework.mucp.driver;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.catalog.MucpCatalog;
import com.omni.framework.mucp.catalog.MucpDriverBinding;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.module.MucpAssembler;
import com.omni.framework.mucp.module.ConnectorModule;
import com.omni.framework.mucp.util.Hashes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 默认驱动注册表：代码侧自声明 + 配置侧覆盖，两层进同一张表。
 *
 * <p>启动顺序：ServiceLoader 扫描 {@link ConnectorModule}（连接器域声明：驱动 + 默认授权）→
 * 用目录里的 {@code mucpDrivers} 按 id 覆盖（换实现、换默认、加自定义）→
 * Spring Bean 驱动再由 starter 注册 → 统一校验绑定与唯一性。</p>
 *
 * <p>安全约束：download 来源必须先通过 SHA-256 + HMAC 校验才允许反射实例化。</p>
 */
public class DefaultDriverRegistry implements DriverRegistry {

    private static final Logger LOG = LoggerFactory.getLogger(DefaultDriverRegistry.class);

    /** Spring Bean 驱动的来源标记：实例由容器提供，这里只做登记，不反射实例化。 */
    public static final String SOURCE_SPRING_BEAN = "spring-bean";

    private final Map<String, DriverDescriptor> byId = new LinkedHashMap<String, DriverDescriptor>();
    private final List<URLClassLoader> externalLoaders = new ArrayList<URLClassLoader>();
    private final MucpConfig config;

    public DefaultDriverRegistry(MucpConfig config) {
        this(config, true);
    }

    public DefaultDriverRegistry(MucpConfig config, boolean validate) {
        this.config = config;
        MucpCatalog catalog = config.getCatalog();
        scanCodeDeclared();
        for (MucpCatalog.Driver spec : catalog.drivers()) {
            if (SOURCE_SPRING_BEAN.equalsIgnoreCase(spec.getSource())) {
                // 容器 Bean 由 starter 用真实实例注册，这里跳过反射实例化
                continue;
            }
            applyConfigured(spec);
        }
        if (validate) {
            validate(catalog);
        }
    }

    /**
     * 代码侧声明：ServiceLoader 扫 {@link ConnectorModule}，一个类给齐连接器身份、驱动与默认授权。
     *
     * <p>不再扫 {@code MucpDriver}：驱动脱离连接器域单独出现，正是"驱动在、连接器不在"
     * 这类启动期错误的来源。</p>
     */
    private void scanCodeDeclared() {
        for (ConnectorModule module : MucpAssembler.modules()) {
            MucpDriver driver = module.driver();
            if (driver == null) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "模块 " + module.getClass().getName() + " 未提供驱动");
            }
            MucpDriverBinding binding = driver.getClass().getAnnotation(MucpDriverBinding.class);
            if (binding == null) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "驱动 " + driver.getClass().getName()
                                + " 未使用 @MucpDriverBinding 声明 id 与 connector");
            }
            if (!module.connector().equals(binding.connector())) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "模块 " + module.getClass().getName() + " 声明连接器 " + module.connector()
                                + "，但驱动注解绑定的是 " + binding.connector());
            }
            MucpCatalog.Driver spec = new MucpCatalog.Driver();
            spec.setId(binding.id());
            spec.setConnectorId(binding.connector());
            spec.setClassName(driver.getClass().getName());
            spec.setSource(MucpCatalog.SOURCE_BUILTIN);
            spec.setDefaultDriver(binding.defaultDriver());
            spec.setOrigin("code");
            register(new DriverDescriptor(spec, driver));
            if (module.auth() != null) {
                // 域默认进基础层：配置可用同 id 覆盖它，解析链缺省时才落到这里
                config.authStrategyRegistry().registerDefault(module.auth());
                config.getCatalog().setDefaultAuth(module.connector(), module.auth().id());
            }
        }
    }

    /** 配置覆盖：同 id 且同实现类时只更新元数据，否则按来源重新实例化。 */
    private void applyConfigured(MucpCatalog.Driver spec) {
        DriverDescriptor existing = byId.get(spec.getId());
        boolean sameClass = existing != null
                && existing.getClassName() != null
                && existing.getClassName().equals(spec.getClassName());
        if (sameClass) {
            register(new DriverDescriptor(spec, existing.getDriver()));
            configure(existing.getDriver(), spec);
            LOG.info("driver overridden id={} connector={} default={}",
                    spec.getId(), spec.getConnectorId(), spec.isDefaultDriver());
            return;
        }
        try {
            MucpDriver driver = instantiate(spec);
            configure(driver, spec);
            register(new DriverDescriptor(spec, driver));
            LOG.info("driver loaded id={} source={} className={} connector={}",
                    spec.getId(), spec.getSource(), spec.getClassName(), spec.getConnectorId());
        } catch (MucpException e) {
            throw e;
        } catch (Exception e) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动加载失败: " + spec.getId(), e);
        }
    }

    private void configure(MucpDriver driver, MucpCatalog.Driver spec) {
        if (driver == null || spec == null) {
            return;
        }
        try {
            driver.configure(spec);
        } catch (RuntimeException e) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动配置注入失败: " + spec.getId(), e);
        }
    }

    private MucpDriver instantiate(MucpCatalog.Driver spec) throws Exception {
        String source = spec.getSource() == null ? MucpCatalog.SOURCE_BUILTIN : spec.getSource();
        Class<?> clazz;
        if ("download".equalsIgnoreCase(source)) {
            verify(spec);
            clazz = loadFromDownload(spec);
        } else if ("classpath".equalsIgnoreCase(source) || "builtin".equalsIgnoreCase(source)) {
            clazz = Class.forName(spec.getClassName(), true,
                    Thread.currentThread().getContextClassLoader());
        } else {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "未知驱动来源: " + source + "（支持 builtin/classpath/download）");
        }
        if (!MucpDriver.class.isAssignableFrom(clazz)) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动类未实现 MucpDriver: " + clazz.getName());
        }
        MucpDriver driver = (MucpDriver) clazz.getDeclaredConstructor().newInstance();
        // 配置只能改实现类 / 来源 / 默认标记，身份（id、connector）以代码声明为准
        MucpDriverBinding binding = driver.getClass().getAnnotation(MucpDriverBinding.class);
        if (binding == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动 " + clazz.getName() + " 未使用 @MucpDriverBinding 声明 id 与 connector");
        }
        if (!binding.id().equals(spec.getId()) || !binding.connector().equals(spec.getConnectorId())) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "驱动 " + clazz.getName() + " 的身份与配置不一致：配置 id=" + spec.getId()
                            + " connector=" + spec.getConnectorId()
                            + "，注解 id=" + binding.id() + " connector=" + binding.connector());
        }
        return driver;
    }

    /** 下载驱动：签名覆盖描述字段，sha256 覆盖 jar 字节，双校验通过才加载。 */
    private void verify(MucpCatalog.Driver spec) {
        DriverDescriptor descriptor = new DriverDescriptor(spec, null);
        if (spec.getSha256() == null || spec.getSignature() == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED,
                    "download 驱动必须声明 sha256（jar 摘要）与 signature（描述签名）: " + spec.getId());
        }
        if (!Hashes.secureEquals(Hashes.hmacSha256(descriptor.signedContent(), config.runtime().getSigningSecret()),
                spec.getSignature())) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED,
                    "驱动描述签名校验失败: " + spec.getId());
        }
    }

    private Class<?> loadFromDownload(MucpCatalog.Driver spec) throws Exception {
        String location = spec.getLocation();
        if (location == null || location.trim().isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                    "download 驱动缺少 location: " + spec.getId());
        }
        File temp = File.createTempFile("mucp-driver-" + spec.getId() + "-", ".jar");
        temp.deleteOnExit();
        byte[] bytes = readBytes(new URL(location).openStream());
        if (!Hashes.secureEquals(Hashes.sha256(bytes), spec.getSha256())) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_INTEGRITY_FAILED,
                    "下载驱动包 SHA-256 校验失败: " + spec.getId());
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
        return Class.forName(spec.getClassName(), true, loader);
    }

    /** 注册后统一校验：绑定存在、类名唯一、每个连接器有且只有一个默认驱动。 */
    public void validate(MucpCatalog catalog) {
        List<String> classOwners = new ArrayList<String>();
        for (DriverDescriptor descriptor : byId.values()) {
            if (catalog.connector(descriptor.getConnectorId()) == null) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "驱动 " + descriptor.getId() + " 声明的连接器 "
                                + descriptor.getConnectorId() + " 不存在");
            }
            if (classOwners.contains(descriptor.getClassName())) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "驱动类名重复: " + descriptor.getClassName());
            }
            classOwners.add(descriptor.getClassName());
        }
        for (MucpCatalog.Connector connector : catalog.connectors()) {
            List<DriverDescriptor> list = new ArrayList<DriverDescriptor>(forConnector(connector.getId()));
            if (list.isEmpty()) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "连接器 " + connector.getId() + " 没有可用驱动");
            }
            int defaults = 0;
            for (DriverDescriptor descriptor : list) {
                if (descriptor.isDefaultDriver()) {
                    defaults++;
                }
            }
            if (defaults > 1) {
                throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND,
                        "连接器 " + connector.getId() + " 有多个默认驱动");
            }
            LOG.info("driver bound connector={} drivers={} default={}",
                    connector.getId(), list.size(), defaults == 1 ? "explicit" : "first");
        }
    }

    @Override
    public void register(DriverDescriptor descriptor) {
        if (descriptor == null || descriptor.getId() == null) {
            throw new MucpException(MucpErrorCode.MUCP_CONNECTOR_NOT_FOUND, "驱动 id 不能为空");
        }
        byId.put(descriptor.getId(), descriptor);
        bind(descriptor.getDriver());
    }

    /** 装配驱动：注入运行时选项、授权策略注册表与本连接器的能力层，然后登记到全局驱动表。 */
    private void bind(MucpDriver driver) {
        if (driver == null) {
            return;
        }
        driver.bind(config.runtime(), config.authStrategyRegistry(),
                config.connectorRegistry().get(driver.connectorType()));
        // 注册表负责"驱动从哪来、怎么配"，运行时取连接只看驱动管理器的静态表
        MucpDriverManager.registerDriver(driver);
    }

    @Override
    public Collection<DriverDescriptor> descriptors() {
        return new ArrayList<DriverDescriptor>(byId.values());
    }

    @Override
    public DriverDescriptor descriptor(String id) {
        return id == null ? null : byId.get(id);
    }

    @Override
    public DriverDescriptor resolve(String ref) {
        if (ref == null || ref.trim().isEmpty()) {
            return null;
        }
        String value = ref.trim();
        DriverDescriptor byKey = byId.get(value);
        if (byKey != null) {
            return byKey;
        }
        for (DriverDescriptor descriptor : byId.values()) {
            if (value.equals(descriptor.getClassName())) {
                return descriptor;
            }
        }
        return null;
    }

    @Override
    public DriverDescriptor defaultFor(String connectorId) {
        DriverDescriptor first = null;
        for (DriverDescriptor descriptor : byId.values()) {
            if (!descriptor.getConnectorId().equals(connectorId)) {
                continue;
            }
            if (first == null) {
                first = descriptor;
            }
            if (descriptor.isDefaultDriver()) {
                return descriptor;
            }
        }
        return first;
    }

    @Override
    public Collection<DriverDescriptor> forConnector(String connectorId) {
        List<DriverDescriptor> result = new ArrayList<DriverDescriptor>();
        for (DriverDescriptor descriptor : byId.values()) {
            if (descriptor.getConnectorId().equals(connectorId)) {
                result.add(descriptor);
            }
        }
        return result;
    }

    @Override
    public MucpDriver driver(String id) {
        DriverDescriptor descriptor = byId.get(id);
        return descriptor == null ? null : descriptor.getDriver();
    }

    public void close() {
        // 只注销本注册表登记过的实例，不误删别的配置注册的同 id 驱动
        for (DriverDescriptor descriptor : byId.values()) {
            MucpDriverManager.deregisterDriver(descriptor.getDriver());
        }
        for (URLClassLoader loader : externalLoaders) {
            try {
                loader.close();
            } catch (java.io.IOException ignored) {
                // 幂等关闭
            }
        }
        externalLoaders.clear();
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
}
