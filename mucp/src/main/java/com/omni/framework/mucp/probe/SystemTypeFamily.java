package com.omni.framework.mucp.probe;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 系统类型族：四大类（web / database / ssh / mail）与各自覆盖的小类 systemType。
 *
 * <p>指纹探测与端点配置给出的往往是大类下的小类（github / mysql / 163 / linux），
 * 而连接器与驱动是按四大类组织的。本表提供：
 * <ul>
 *   <li>{@link #familyOf(String)} 小类 → 大类（web/database/ssh/mail）；</li>
 *   <li>{@link #connectorTypeOf(String)} 小类 → 大类连接器 id；</li>
 *   <li>{@link #systemTypesOf(String)} 大类 → 该类全部系统类型。</li>
 * </ul>
 * 于是用户只在端点写小类 systemType，即可自动关联到大类驱动与连接器。
 * 对照 JDBC：大类如 "database"，小类如 "mysql"/"oracle"，驱动类名由 driver 配置决定。</p>
 */
public final class SystemTypeFamily {

    public static final String WEB = "web";
    public static final String DATABASE = "database";
    public static final String SSH = "ssh";
    public static final String MAIL = "mail";

    private static final Map<String, String> FAMILY_OF = new LinkedHashMap<String, String>();
    private static final Map<String, List<String>> TYPES_OF = new LinkedHashMap<String, List<String>>();

    static {
        register(WEB, "web", "http", "https", "http-service", "github", "gitee", "gitlab", "website");
        register(DATABASE, "database", "mysql", "mariadb", "postgresql", "pg", "oracle", "sqlserver", "mssql");
        register(SSH, "ssh", "linux", "unix");
        register(MAIL, "mail", "163", "qq-mail", "exchange", "gmail", "outlook", "imap", "smtp", "pop3");
    }

    private static void register(String family, String... types) {
        List<String> list = new ArrayList<String>();
        for (String type : types) {
            list.add(type);
            FAMILY_OF.put(type, family);
        }
        TYPES_OF.put(family, Collections.unmodifiableList(list));
    }

    /** 小类 → 大类；未知或空返回 null。 */
    public static String familyOf(String systemType) {
        return systemType == null ? null : FAMILY_OF.get(systemType.trim().toLowerCase());
    }

    /** 小类 → 大类连接器 id（如 web-connector）；未知返回 null。 */
    public static String connectorTypeOf(String systemType) {
        String family = familyOf(systemType);
        return family == null ? null : family + "-connector";
    }

    /** 大类 → 该类全部系统类型（含大类自身）；未知返回空列表。 */
    public static List<String> systemTypesOf(String family) {
        List<String> types = family == null ? null : TYPES_OF.get(family.toLowerCase());
        return types == null ? Collections.<String>emptyList() : types;
    }

    /** 是否为四大类之一。 */
    public static boolean isFamily(String value) {
        return value != null && TYPES_OF.containsKey(value.toLowerCase());
    }

    private SystemTypeFamily() {
    }
}
