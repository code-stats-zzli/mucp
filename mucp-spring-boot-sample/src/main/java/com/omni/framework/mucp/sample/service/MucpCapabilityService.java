package com.omni.framework.mucp.sample.service;

import com.omni.framework.mucp.MucpConfig;
import com.omni.framework.mucp.builder.MucpSessionBuilder;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.CapabilityInvocation;
import com.omni.framework.mucp.message.MucpSession;
import com.omni.framework.mucp.resolver.ResolvedEndpoint;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 业务能力服务层：把通用 {@code sessionManager.invoke(sessionId, capability, params)}
 * 封装成四类语义方法，供业务代码/控制器直接调用。
 *
 * <p>建连统一走 {@link MucpSessionBuilder#build}：URL + props 进，会话 + 活连接出，
 * 六步骤全部内化。本类不依赖任何 HTTP 类型（Controller 才处理 Request/Response）。</p>
 */
@Service
public class MucpCapabilityService {

    private final MucpSessionBuilder sessionBuilder;
    private final MucpConfig config;
    private final Map<String, String> sessionsByKey = new ConcurrentHashMap<String, String>();

    public MucpCapabilityService(MucpSessionBuilder sessionBuilder, MucpConfig config) {
        this.sessionBuilder = sessionBuilder;
        this.config = config;
    }

    /** 显式连接：业务可在启动或调度时预热会话。 */
    public synchronized String connect(String key) {
        ResolvedEndpoint resolved = config.resolved(key);
        if (resolved == null) {
            throw new IllegalArgumentException("未配置的 endpoint key: " + key);
        }
        // URL 只带系统/主机/端口/库；驱动、认证、凭证等差异走 props
        MucpSession session = sessionBuilder.build(urlOf(resolved), propsOf(resolved));
        sessionsByKey.put(key, session.getSessionId());
        return session.getSessionId();
    }

    public String close(String key) {
        String sessionId = sessionsByKey.remove(key);
        if (sessionId != null) {
            sessionBuilder.sessionManager().close(sessionId);
        }
        return sessionId;
    }

    /** Web：抓取页面（等价 HTTP GET，沿用登录后的 Cookie）。 */
    public PageResult fetchPage(String key, String url) {
        Map<String, String> params = new LinkedHashMap<String, String>();
        if (url != null && !url.trim().isEmpty()) {
            params.put("url", url);
        }
        Map<String, Object> data = invoke(key, "fetchPage", params);
        PageResult result = new PageResult();
        result.url = str(data, "url");
        result.status = num(data, "status");
        result.contentType = str(data, "contentType");
        result.bodyPreview = str(data, "bodyPreview");
        result.bytes = num(data, "bytes");
        result.mock = bool(data, "mock");
        return result;
    }

    /** Database：执行 SQL 查询（真实模式走 JDBC）。 */
    public QueryResult query(String key, String sql) {
        Map<String, String> params = Collections.singletonMap("sql", sql);
        Map<String, Object> data = invoke(key, "query", params);
        QueryResult result = new QueryResult();
        result.sql = str(data, "sql");
        result.rows = list(data, "rows");
        result.rowCount = num(data, "rowCount");
        result.mock = bool(data, "mock");
        return result;
    }

    /** SSH：执行命令（真实模式走 JSch ChannelExec）。 */
    public ExecResult exec(String key, String command) {
        Map<String, String> params = Collections.singletonMap("command", command);
        Map<String, Object> data = invoke(key, "exec", params);
        ExecResult result = new ExecResult();
        result.command = str(data, "command");
        result.stdout = str(data, "stdout");
        result.stderr = str(data, "stderr");
        result.exitCode = num(data, "exitCode");
        result.mock = bool(data, "mock");
        return result;
    }

    /** Mail：列出邮件（真实模式走 IMAP）。 */
    public MailListResult listMessages(String key, String folder, int limit) {
        Map<String, String> params = new LinkedHashMap<String, String>();
        if (folder != null && !folder.trim().isEmpty()) {
            params.put("folder", folder);
        }
        params.put("limit", String.valueOf(limit));
        Map<String, Object> data = invoke(key, "listMessages", params);
        MailListResult result = new MailListResult();
        result.folder = str(data, "folder");
        result.messages = list(data, "messages");
        result.count = num(data, "count");
        result.mock = bool(data, "mock");
        return result;
    }

    /** 统一调用：会话失效时自动重连一次再重试。 */
    private Map<String, Object> invoke(String key, String capability, Map<String, String> params) {
        String sessionId = sessionsByKey.get(key);
        if (sessionId == null) {
            sessionId = connect(key);
        }
        try {
            return dataOf(sessionBuilder.sessionManager().invoke(sessionId, capability, params));
        } catch (MucpException e) {
            if (e.getCode() == MucpErrorCode.MUCP_SESSION_EXPIRED) {
                sessionId = connect(key);
                return dataOf(sessionBuilder.sessionManager().invoke(sessionId, capability, params));
            }
            throw e;
        }
    }

    /** 由解析结果还原 mucp URL。 */
    private static String urlOf(ResolvedEndpoint resolved) {
        StringBuilder url = new StringBuilder("mucp:");
        url.append(resolved.getSystemKey()).append("://").append(resolved.getHost());
        if (resolved.getPort() != null) {
            url.append(':').append(resolved.getPort());
        }
        if (resolved.getSubsystem() != null && !resolved.getSubsystem().trim().isEmpty()) {
            url.append('/').append(resolved.getSubsystem());
        }
        return url.toString();
    }

    /** 解析结果里塞不进 URL 的差异项。 */
    private static Map<String, String> propsOf(ResolvedEndpoint resolved) {
        Map<String, String> props = new LinkedHashMap<String, String>();
        put(props, "credential", resolved.getCredentialRef());
        put(props, "driver", resolved.getMucpDriverId());
        put(props, "auth", resolved.getAuth());
        return props;
    }

    private static void put(Map<String, String> props, String key, String value) {
        if (value != null && !value.trim().isEmpty()) {
            props.put(key, value);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(CapabilityInvocation invocation) {
        if (invocation == null) {
            throw new IllegalStateException("能力调用无返回");
        }
        if (!invocation.isSuccess()) {
            throw new IllegalStateException("能力 " + invocation.getCapability() + " 执行失败: "
                    + invocation.getError());
        }
        Object data = invocation.getData();
        if (data instanceof Map) {
            return (Map<String, Object>) data;
        }
        return Collections.emptyMap();
    }

    private static String str(Map<String, Object> data, String key) {
        Object value = data.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private static int num(Map<String, Object> data, String key) {
        Object value = data.get(key);
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        return value == null ? 0 : parseInt(String.valueOf(value));
    }

    private static int parseInt(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static boolean bool(Map<String, Object> data, String key) {
        Object value = data.get(key);
        return value instanceof Boolean && (Boolean) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Map<String, Object> data, String key) {
        Object value = data.get(key);
        if (value instanceof List) {
            return (List<Map<String, Object>>) value;
        }
        return Collections.emptyList();
    }

    // ===== 强类型结果：服务层只返回数据，不返回 CapabilityInvocation 或 HTTP 类型 =====

    public static class PageResult {
        public String url;
        public int status;
        public String contentType;
        public String bodyPreview;
        public int bytes;
        public boolean mock;

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            map.put("url", url);
            map.put("status", status);
            map.put("contentType", contentType);
            map.put("bodyPreview", bodyPreview);
            map.put("bytes", bytes);
            map.put("mock", mock);
            return map;
        }
    }

    public static class QueryResult {
        public String sql;
        public List<Map<String, Object>> rows;
        public int rowCount;
        public boolean mock;

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            map.put("sql", sql);
            map.put("rows", rows);
            map.put("rowCount", rowCount);
            map.put("mock", mock);
            return map;
        }
    }

    public static class ExecResult {
        public String command;
        public String stdout;
        public String stderr;
        public int exitCode;
        public boolean mock;

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            map.put("command", command);
            map.put("stdout", stdout);
            map.put("stderr", stderr);
            map.put("exitCode", exitCode);
            map.put("mock", mock);
            return map;
        }
    }

    public static class MailListResult {
        public String folder;
        public List<Map<String, Object>> messages;
        public int count;
        public boolean mock;

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            map.put("folder", folder);
            map.put("messages", messages);
            map.put("count", count);
            map.put("mock", mock);
            return map;
        }
    }
}
