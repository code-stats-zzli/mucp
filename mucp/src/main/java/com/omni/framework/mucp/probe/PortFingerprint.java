package com.omni.framework.mucp.probe;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 常见端口指纹表（与 CodeStats PresetCatalog 的思路一致）。 */
public final class PortFingerprint {

    private static final Map<Integer, String> SYSTEM_TYPES = new LinkedHashMap<Integer, String>();
    private static final Map<Integer, String> PROTOCOLS = new LinkedHashMap<Integer, String>();

    static {
        add(3306, "mysql", "mysql-wire");
        add(3307, "mysql", "mysql-wire");
        add(5432, "postgresql", "postgresql-wire");
        add(22, "ssh", "ssh");
        add(80, "web", "http");
        add(443, "web", "https");
        add(8080, "web", "http");
        add(8443, "web", "https");
        add(25, "mail", "smtp");
        add(465, "mail", "smtps");
        add(587, "mail", "smtp");
        add(110, "mail", "pop3");
        add(143, "mail", "imap");
        add(993, "mail", "imaps");
        add(995, "mail", "pop3s");
    }

    private static void add(int port, String systemType, String protocol) {
        SYSTEM_TYPES.put(port, systemType);
        PROTOCOLS.put(port, protocol);
    }

    private PortFingerprint() {
    }

    public static String systemType(int port) {
        return SYSTEM_TYPES.get(port);
    }

    public static String protocol(int port) {
        return PROTOCOLS.get(port);
    }

    public static int confidence(int port) {
        return SYSTEM_TYPES.containsKey(port) ? 90 : 20;
    }

    public static Map<Integer, String> all() {
        return Collections.unmodifiableMap(SYSTEM_TYPES);
    }
}
