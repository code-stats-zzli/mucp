package com.omni.framework.mucp.auth.cas;

import java.util.List;
import java.util.Map;

/**
 * CAS 的 HTTP 传输端口：抽出来是为了让 CasAuthFlow 可注入假实现做单测，
 * 不需要真实 CAS Server。默认实现走 JDK HttpURLConnection。
 */
public interface CasHttp {

    /** 一次 HTTP 响应。 */
    final class Response {
        public final int status;
        public final String body;
        public final String location;
        public final List<String> setCookies;

        public Response(int status, String body, String location, List<String> setCookies) {
            this.status = status;
            this.body = body == null ? "" : body;
            this.location = location;
            this.setCookies = setCookies;
        }

        public boolean redirected() {
            return status >= 300 && status < 400 && location != null && !location.isEmpty();
        }
        public boolean ok() { return status >= 200 && status < 400; }
    }

    String id();

    /** GET 请求；cookieHeader 为本域应携带的 Cookie 头，可为 null。 */
    Response get(String url, String cookieHeader);

    /** POST 表单；body 为已编码的 x-www-form-urlencoded。 */
    Response post(String url, String body, String cookieHeader);
}
