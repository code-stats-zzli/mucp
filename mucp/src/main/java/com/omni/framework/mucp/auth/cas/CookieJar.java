package com.omni.framework.mucp.auth.cas;

import java.util.List;
import java.util.Map;

/** 扩展点 3：按域隔离的 Cookie 容器。CAS 域与业务域必须分开，否则会串会话。 */
public interface CookieJar {

    String id();

    /** 记录某 URL 返回的 Set-Cookie。 */
    void store(String url, List<String> setCookies);

    /** 取某 URL 请求应携带的 Cookie 头（只含 name=value）。 */
    String cookieHeader(String url);

    /** 快照当前全部 Cookie（用于 attempt 挂起时保存敏感态）。 */
    Map<String, Map<String, String>> snapshot();

    /** 从快照恢复。 */
    void restore(Map<String, Map<String, String>> snapshot);

    void clear();
}
