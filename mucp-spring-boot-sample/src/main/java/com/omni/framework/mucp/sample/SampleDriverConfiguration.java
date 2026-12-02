package com.omni.framework.mucp.sample;

import com.omni.framework.mucp.RuntimeConfig;
import com.omni.framework.mucp.driver.DriverDescriptor;
import com.omni.framework.mucp.driver.builtin.BuiltinWebDriver;
import com.omni.framework.mucp.sample.auth.BeanTokenStrategy;
import com.omni.framework.mucp.sample.driver.SpringBeanWebDriver;
import com.omni.framework.mucp.spring.MucpDriverCustomizer;
import com.omni.framework.mucp.util.Hashes;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

/**
 * 编程式示例：download 来源驱动 + Spring Bean 驱动/授权策略。
 *
 * <p>下载驱动的 sha256 依赖实际 jar 字节、signature 依赖运行时签名密钥，
 * 因此不能静态写在 yml 里，必须在注册表创建前由 MucpDriverCustomizer 计算。</p>
 */
@Configuration(proxyBeanMethods = false)
public class SampleDriverConfiguration {

    @Bean
    public MucpDriverCustomizer sampleDriverCustomizer() {
        return new MucpDriverCustomizer() {
            @Override
            public void customize(RuntimeConfig config) {
                // BeanToken 策略作为 Bean 直接覆盖 classpath 驱动的授权策略
                RuntimeConfig.DriverConfig web = config.getDrivers().get("sample-web-driver");
                if (web != null) {
                    web.setAuthStrategy("bean-token");
                }

                RuntimeConfig.DriverConfig download = new RuntimeConfig.DriverConfig();
                download.setId("web-driver");
                download.setSource("download");
                download.setClassName(BuiltinWebDriver.class.getName());
                download.setVersion("2.0.0");
                download.setConnectorType("web-connector");
                download.setSystemTypes(Arrays.asList("web"));
                download.setProtocols(Arrays.asList("https", "http"));
                download.setPriority(200);
                download.setAuthStrategy("oauth2-demo");
                try {
                    File jar = resolveDriverJar();
                    byte[] bytes = Files.readAllBytes(jar.toPath());
                    download.setLocation(jar.toURI().toURL().toExternalForm());
                    download.setSha256(Hashes.sha256(bytes));
                    download.setSignature(Hashes.hmacSha256(
                            new DriverDescriptor(download, null).signedContent(), config.getSigningSecret()));
                } catch (Exception e) {
                    throw new IllegalStateException("无法准备 download 来源驱动包", e);
                }
                config.driversForWrite().put(download.getId(), download);
            }
        };
    }

    @Bean
    public SpringBeanWebDriver springBeanWebDriver() {
        return new SpringBeanWebDriver();
    }

    @Bean
    public BeanTokenStrategy beanTokenStrategy() {
        return new BeanTokenStrategy();
    }

    /**
     * 三种运行形态都能拿到含驱动实现类的 jar：
     * IDE 用本地仓库安装的核心 jar；胖 jar 从 BOOT-INF/lib 解出；普通目录则临时打包。
     */
    private static File resolveDriverJar() throws Exception {
        URL location = BuiltinWebDriver.class.getProtectionDomain().getCodeSource().getLocation();
        if ("jar".equals(location.getProtocol())) {
            String spec = location.toExternalForm();
            int bang = spec.indexOf("!/");
            if (bang > 0) {
                String outer = spec.substring("jar:".length(), bang);
                String inner = spec.substring(bang + 2);
                if (inner.endsWith("!/")) {
                    inner = inner.substring(0, inner.length() - 2);
                }
                JarFile jar = new JarFile(new File(new URL(outer).toURI()));
                try {
                    JarEntry entry = jar.getJarEntry(inner);
                    if (entry != null) {
                        return copyToTemp(jar.getInputStream(entry));
                    }
                } finally {
                    jar.close();
                }
            }
        }
        File source = new File(location.toURI());
        if (source.isFile() && source.getName().endsWith(".jar")) {
            return source;
        }
        File installed = new File(System.getProperty("user.home"),
                ".m2/repository/com/omni/framework/mucp/1.0.0/mucp-1.0.0.jar");
        if (installed.isFile()) {
            return installed;
        }
        return jarFromDirectory(source);
    }

    private static File copyToTemp(InputStream in) throws Exception {
        File temp = File.createTempFile("mucp-download-driver-", ".jar");
        temp.deleteOnExit();
        OutputStream out = new FileOutputStream(temp);
        try {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        } finally {
            out.close();
            in.close();
        }
        return temp;
    }

    private static File jarFromDirectory(File dir) throws Exception {
        File temp = File.createTempFile("mucp-download-driver-", ".jar");
        temp.deleteOnExit();
        JarOutputStream out = new JarOutputStream(new FileOutputStream(temp));
        try {
            addEntries(out, dir, dir);
        } finally {
            out.close();
        }
        return temp;
    }

    private static void addEntries(JarOutputStream out, File root, File current) throws Exception {
        File[] children = current.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            String name = root.toPath().relativize(child.toPath()).toString().replace('\\', '/');
            if (child.isDirectory()) {
                out.putNextEntry(new JarEntry(name + "/"));
                out.closeEntry();
                addEntries(out, root, child);
            } else {
                out.putNextEntry(new JarEntry(name));
                Files.copy(child.toPath(), out);
                out.closeEntry();
            }
        }
    }
}
