package com.omni.framework.mucp.profile;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 内置小类档案：把常见系统的已知信息固化在代码里，让用户配置尽可能少。
 *
 * <p>一个小类档案回答六个问题：属于哪个大类、用哪个连接器、默认端口、默认协议、
 * 小类驱动的底层类名与版本、默认认证方式。用户在端点里只写名字（或 URL），
 * 其余由 {@link #of(String)} / {@link #infer(String, Integer)} 自动补全。</p>
 *
 * <p>概念分层：
 * <ul>
 *   <li>大类（web/database/ssh/mail）无版本概念，靠 id 或 class 匹配，内建兜底；</li>
 *   <li>小类（github/mysql/163/linux…）才带 className@version，即本档案里的
 *       {@code driverClass} + {@code driverVersion}；</li>
 *   <li>大类驱动负责"加载小类驱动类 → 获取连接 → 授权"，档案提供被加载的类名。</li>
 * </ul>
 * 用户可用 {@link #register(Profile)} 按 systemType 覆盖内置档案，优先级高于内置。</p>
 */
public final class BuiltinProfiles {

    private static final Map<String, Profile> PROFILES = new LinkedHashMap<String, Profile>();

    static {
        // ===== web 大类 =====
        register(profile("web", "web", "web-connector", 443, "https", null, null,
                "java.net.HttpURLConnection", "1.0.0", "web-driver", "form-cookie", "PASSWORD"));
        register(profile("http", "web", "web-connector", 80, "http", null, null,
                "java.net.HttpURLConnection", "1.0.0", "web-driver", "form-cookie", "PASSWORD"));
        register(profile("https", "web", "web-connector", 443, "https", null, null,
                "java.net.HttpURLConnection", "1.0.0", "web-driver", "form-cookie", "PASSWORD"));
        register(profile("github", "web", "web-connector", 443, "https", "github.com",
                "https://github.com/login", "java.net.HttpURLConnection", "1.0.0",
                "web-driver", "token-header", "TOKEN"));
        register(profile("gitee", "web", "web-connector", 443, "https", "gitee.com",
                "https://gitee.com/login", "java.net.HttpURLConnection", "1.0.0",
                "web-driver", "form-cookie", "PASSWORD"));
        register(profile("gitlab", "web", "web-connector", 443, "https", "gitlab.com",
                "https://gitlab.com/users/sign_in", "java.net.HttpURLConnection", "1.0.0",
                "web-driver", "token-header", "TOKEN"));
        register(profile("website", "web", "web-connector", 443, "https", null, null,
                "java.net.HttpURLConnection", "1.0.0", "web-driver", "form-cookie", "PASSWORD"));

        // ===== database 大类 =====
        register(profile("database", "database", "database-connector", 3306, "mysql-wire", null, null,
                "com.mysql.cj.jdbc.Driver", "8.0.36", "database-driver", "password", "PASSWORD"));
        register(profile("mysql", "database", "database-connector", 3306, "mysql-wire", "127.0.0.1", null,
                "com.mysql.cj.jdbc.Driver", "8.0.36", "database-driver", "password", "PASSWORD"));
        register(profile("mariadb", "database", "database-connector", 3306, "mysql-wire", "127.0.0.1", null,
                "com.mysql.cj.jdbc.Driver", "8.0.36", "database-driver", "password", "PASSWORD"));
        register(profile("postgresql", "database", "database-connector", 5432, "postgresql-wire", "127.0.0.1", null,
                "org.postgresql.Driver", "42.7.0", "database-driver", "password", "PASSWORD"));
        register(profile("pg", "database", "database-connector", 5432, "postgresql-wire", "127.0.0.1", null,
                "org.postgresql.Driver", "42.7.0", "database-driver", "password", "PASSWORD"));
        register(profile("oracle", "database", "database-connector", 1521, "oracle-wire", "127.0.0.1", null,
                "oracle.jdbc.OracleDriver", "19.3.0", "database-driver", "password", "PASSWORD"));
        register(profile("sqlserver", "database", "database-connector", 1433, "tds", "127.0.0.1", null,
                "com.microsoft.sqlserver.jdbc.SQLServerDriver", "12.6.0", "database-driver", "password", "PASSWORD"));
        register(profile("mssql", "database", "database-connector", 1433, "tds", "127.0.0.1", null,
                "com.microsoft.sqlserver.jdbc.SQLServerDriver", "12.6.0", "database-driver", "password", "PASSWORD"));

        // ===== ssh 大类 =====
        register(profile("ssh", "ssh", "ssh-connector", 22, "ssh", "127.0.0.1", null,
                "com.jcraft.jsch.JSch", "1.0.0", "ssh-driver", "password", "PASSWORD"));
        register(profile("linux", "ssh", "ssh-connector", 22, "ssh", "127.0.0.1", null,
                "com.jcraft.jsch.JSch", "1.0.0", "ssh-driver", "password", "PASSWORD"));
        register(profile("unix", "ssh", "ssh-connector", 22, "ssh", "127.0.0.1", null,
                "com.jcraft.jsch.JSch", "1.0.0", "ssh-driver", "password", "PASSWORD"));

        // ===== mail 大类 =====
        register(profile("mail", "mail", "mail-connector", 993, "imaps", null, null,
                "jakarta.mail.Session", "2.0.0", "mail-driver", "imap-password", "PASSWORD"));
        register(profile("163", "mail", "mail-connector", 993, "imaps", "imap.163.com", null,
                "jakarta.mail.Session", "2.0.0", "mail-driver", "imap-password", "PASSWORD"));
        register(profile("qq-mail", "mail", "mail-connector", 993, "imaps", "imap.qq.com", null,
                "jakarta.mail.Session", "2.0.0", "mail-driver", "imap-password", "PASSWORD"));
        register(profile("gmail", "mail", "mail-connector", 993, "imaps", "imap.gmail.com", null,
                "jakarta.mail.Session", "2.0.0", "mail-driver", "imap-password", "PASSWORD"));
        register(profile("outlook", "mail", "mail-connector", 993, "imaps", "outlook.office365.com", null,
                "jakarta.mail.Session", "2.0.0", "mail-driver", "imap-password", "PASSWORD"));
        register(profile("exchange", "mail", "mail-connector", 993, "imaps", "outlook.office365.com", null,
                "jakarta.mail.Session", "2.0.0", "mail-driver", "imap-password", "PASSWORD"));
        register(profile("imap", "mail", "mail-connector", 993, "imaps", null, null,
                "jakarta.mail.Session", "2.0.0", "mail-driver", "imap-password", "PASSWORD"));
        register(profile("smtp", "mail", "mail-connector", 465, "smtps", null, null,
                "jakarta.mail.Session", "2.0.0", "mail-driver", "imap-password", "PASSWORD"));
        register(profile("pop3", "mail", "mail-connector", 995, "pop3s", null, null,
                "jakarta.mail.Session", "2.0.0", "mail-driver", "imap-password", "PASSWORD"));
    }

    private static Profile profile(String systemType, String family, String connectorType, int port,
                                   String protocol, String defaultHost, String homeUrl,
                                   String driverClass, String driverVersion, String familyDriverId,
                                   String authStrategy, String credentialType) {
        return new Profile(systemType, family, connectorType, port, protocol, defaultHost, homeUrl,
                driverClass, driverVersion, familyDriverId, authStrategy, credentialType);
    }

    /** 按 systemType 覆盖或新增档案；用户配置优先于内置。 */
    public static void register(Profile profile) {
        if (profile != null && profile.systemType != null) {
            PROFILES.put(normalize(profile.systemType), profile);
        }
    }

    /** 精确查档案；未知返回 null。 */
    public static Profile of(String systemType) {
        return systemType == null ? null : PROFILES.get(normalize(systemType));
    }

    /**
     * 从地址推断小类档案：先匹配档案里的默认域名，再匹配 JDBC URL 方言，
     * 最后按端口指纹兜底。推断不出返回 null。
     */
    public static Profile infer(String hostOrUrl, Integer port) {
        String text = hostOrUrl == null ? "" : hostOrUrl.toLowerCase(Locale.ROOT).trim();
        if (!text.isEmpty()) {
            for (Profile profile : PROFILES.values()) {
                if (profile.defaultHost != null && text.contains(profile.defaultHost.toLowerCase(Locale.ROOT))) {
                    return profile;
                }
            }
            if (text.startsWith("jdbc:mysql") || text.startsWith("jdbc:mariadb")) {
                return of("mysql");
            }
            if (text.startsWith("jdbc:postgresql")) {
                return of("postgresql");
            }
            if (text.startsWith("jdbc:oracle")) {
                return of("oracle");
            }
            if (text.startsWith("jdbc:sqlserver")) {
                return of("sqlserver");
            }
            if (text.startsWith("jdbc:")) {
                return of("database");
            }
        }
        if (port != null) {
            return byPort(port);
        }
        return null;
    }

    /** 按端口兜底推断，返回该端口最常见的小类档案。 */
    public static Profile byPort(int port) {
        switch (port) {
            case 22: return of("ssh");
            case 80: return of("http");
            case 443: return of("https");
            case 110: return of("pop3");
            case 143: return of("imap");
            case 465: return of("smtp");
            case 993: return of("163");
            case 995: return of("pop3");
            case 1521: return of("oracle");
            case 1433: return of("sqlserver");
            case 3306: return of("mysql");
            case 3307: return of("mysql");
            case 5432: return of("postgresql");
            default: return null;
        }
    }

    /** 全部档案（含用户覆盖），只读。 */
    public static Collection<Profile> all() {
        return Collections.unmodifiableCollection(new ArrayList<Profile>(PROFILES.values()));
    }

    /** 某个大类下的全部小类档案。 */
    public static List<Profile> ofFamily(String family) {
        List<Profile> result = new ArrayList<Profile>();
        if (family == null) {
            return result;
        }
        for (Profile profile : PROFILES.values()) {
            if (family.equalsIgnoreCase(profile.family)) {
                result.add(profile);
            }
        }
        return result;
    }

    private static String normalize(String value) {
        return value.trim().toLowerCase(Locale.ROOT);
    }

    /** 不可变小类档案。 */
    public static final class Profile {
        private final String systemType;
        private final String family;
        private final String connectorType;
        private final int port;
        private final String protocol;
        private final String defaultHost;
        private final String homeUrl;
        private final String driverClass;
        private final String driverVersion;
        private final String familyDriverId;
        private final String authStrategy;
        private final String credentialType;

        public Profile(String systemType, String family, String connectorType, int port, String protocol,
                       String defaultHost, String homeUrl, String driverClass, String driverVersion,
                       String familyDriverId, String authStrategy, String credentialType) {
            this.systemType = systemType;
            this.family = family;
            this.connectorType = connectorType;
            this.port = port;
            this.protocol = protocol;
            this.defaultHost = defaultHost;
            this.homeUrl = homeUrl;
            this.driverClass = driverClass;
            this.driverVersion = driverVersion;
            this.familyDriverId = familyDriverId;
            this.authStrategy = authStrategy;
            this.credentialType = credentialType;
        }

        public String getSystemType() { return systemType; }
        public String getFamily() { return family; }
        public String getConnectorType() { return connectorType; }
        public int getPort() { return port; }
        public String getProtocol() { return protocol; }
        public String getDefaultHost() { return defaultHost; }
        public String getHomeUrl() { return homeUrl; }
        public String getDriverClass() { return driverClass; }
        public String getDriverVersion() { return driverVersion; }
        public String getFamilyDriverId() { return familyDriverId; }
        public String getAuthStrategy() { return authStrategy; }
        public String getCredentialType() { return credentialType; }

        @Override
        public String toString() {
            return systemType + "→" + family + "/" + connectorType + ":" + port;
        }
    }

    private BuiltinProfiles() {
    }
}
