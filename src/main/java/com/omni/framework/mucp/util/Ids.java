package com.omni.framework.mucp.util;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/** 不可预测标识生成：sessionId MUST NOT 包含可推断的端点或凭证信息。 */
public final class Ids {

    private static final SecureRandom RANDOM = new SecureRandom();

    private Ids() {
    }

    /** UUIDv4 + 随机后缀，形如 sess_01HQ...-...-...-...-...-a1b2c3d4 */
    public static String sessionId() {
        return "sess_" + UUID.randomUUID().toString().replace("-", "")
                + "-" + Long.toHexString(RANDOM.nextLong());
    }

    public static String requestId() {
        return "req_" + UUID.randomUUID().toString().replace("-", "");
    }

    public static String nowIso() {
        return DateTimeFormatter.ISO_INSTANT.format(Instant.now());
    }
}
