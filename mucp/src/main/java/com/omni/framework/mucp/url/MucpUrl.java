package com.omni.framework.mucp.url;

import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.Endpoint;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MUCP 连接 URL：底层统一入口。
 *
 * <p>支持两种形态：
 * <ul>
 *   <li>裸端点：{@code host:port}（协议位为空，由 PROBE 推断）</li>
 *   <li>MUCP 协议 URL：{@code mucp:mysql://localhost:3306/demo?useSSL=false}
 *       或 {@code mucp:github//github.com} —— {@code hint} 只是提示（大类或小类均可），
 *       真实类型由探测补全。</li>
 * </ul>
 *
 * <p>URL 只负责拆解，不做任何推断；系统类型、连接器、驱动一律交给下游 Builder。
 */
public final class MucpUrl {

    private static final Pattern MUCP_HINT = Pattern.compile(
            "^mucp:([a-zA-Z][a-zA-Z0-9+._-]*):?//([^/?#]+)(?:/([^?#]*))?(?:\\?([^#]*))?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern MUCP_BARE = Pattern.compile(
            "^mucp://([^/?#]+)(?:/([^?#]*))?(?:\\?([^#]*))?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HOST_PORT = Pattern.compile("^([^:/?#]+):(\\d{1,5})$");

    private final String raw;
    private final boolean mucpScheme;
    private final String hint;
    private final String host;
    private final Integer port;
    private final String path;
    private final Map<String, String> params;

    private MucpUrl(String raw, boolean mucpScheme, String hint, String host,
                    Integer port, String path, Map<String, String> params) {
        this.raw = raw;
        this.mucpScheme = mucpScheme;
        this.hint = hint;
        this.host = host;
        this.port = port;
        this.path = path;
        this.params = Collections.unmodifiableMap(params);
    }

    /** 解析 URL：裸端点或 mucp: 协议 URL；格式错误立即失败，不做猜测。 */
    public static MucpUrl parse(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE, "url 不能为空");
        }
        String value = raw.trim();
        if (value.toLowerCase().startsWith("mucp:")) {
            return parseMucp(value);
        }
        return parseBare(value);
    }

    private static MucpUrl parseMucp(String value) {
        Matcher hinted = MUCP_HINT.matcher(value);
        if (hinted.matches()) {
            String authority = hinted.group(2);
            return build(value, true, hinted.group(1), authority,
                    hinted.group(3), hinted.group(4));
        }
        Matcher bare = MUCP_BARE.matcher(value);
        if (bare.matches()) {
            return build(value, true, null, bare.group(1), bare.group(2), bare.group(3));
        }
        throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                "mucp URL 格式非法（应为 mucp:协议//host:port/db?参数）: " + value);
    }

    private static MucpUrl parseBare(String value) {
        Matcher hostPort = HOST_PORT.matcher(value);
        if (hostPort.matches()) {
            return build(value, false, null, hostPort.group(1) + ":" + hostPort.group(2),
                    null, null);
        }
        if (value.indexOf(':') < 0 && value.indexOf('/') < 0 && value.indexOf('?') < 0) {
            return build(value, false, null, value, null, null);
        }
        throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                "端点 URL 格式非法（应为 host:port 或 mucp:协议//...）: " + value);
    }

    private static MucpUrl build(String raw, boolean scheme, String hint, String authority,
                                 String path, String query) {
        Matcher hostPort = HOST_PORT.matcher(authority == null ? "" : authority);
        String host = hostPort.matches() ? hostPort.group(1) : authority;
        Integer port = hostPort.matches() ? parsePort(hostPort.group(2)) : null;
        if (host == null || host.trim().isEmpty()) {
            throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                    "url 缺少 host: " + raw);
        }
        if (scheme && port == null && hint != null && hint.matches("(?i)mysql|pg|postgres|postgresql|oracle|sqlserver|mssql|redis|mongo|amqp|smtp|imap|pop3")) {
            // 已知带默认端口的协议位允许不写端口，由目录补全
        }
        return new MucpUrl(raw, scheme, hint, host, port, path, parseParams(query));
    }

    private static Integer parsePort(String value) {
        try {
            int port = Integer.parseInt(value);
            if (port < 1 || port > 65535) {
                throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                        "端口越界: " + value);
            }
            return port;
        } catch (NumberFormatException e) {
            throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE, "端口非法: " + value);
        }
    }

    private static Map<String, String> parseParams(String query) {
        Map<String, String> result = new LinkedHashMap<String, String>();
        if (query == null || query.trim().isEmpty()) {
            return result;
        }
        for (String pair : query.split("&")) {
            if (pair.trim().isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String key = (eq < 0 ? pair : pair.substring(0, eq)).trim();
            String value = eq < 0 ? "" : pair.substring(eq + 1).trim();
            if (!key.isEmpty()) {
                result.put(key, decode(value));
            }
        }
        return result;
    }

    private static String decode(String value) {
        try {
            return java.net.URLDecoder.decode(value, "UTF-8");
        } catch (Exception e) {
            return value;
        }
    }

    /** 转成控制面 Endpoint。 */
    public Endpoint toEndpoint() {
        if (port == null) {
            throw new MucpException(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                    "url 缺少端口且无法从目录补全: " + raw);
        }
        return Endpoint.of(host, port);
    }

    public String getRaw() { return raw; }
    public boolean isMucpScheme() { return mucpScheme; }
    public String getHint() { return hint; }
    public String getHost() { return host; }
    public Integer getPort() { return port; }
    public String getPath() { return path; }
    public Map<String, String> getParams() { return params; }

    @Override
    public String toString() {
        return raw;
    }
}
