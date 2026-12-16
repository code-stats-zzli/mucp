package com.omni.framework.mucp.auth.cas;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** ticket 校验成功后从 serviceValidate XML 解析出的用户身份。 */
public final class CasPrincipal {

    private final String username;
    private final Map<String, String> attributes;
    private final String proxyGrantingTicket;

    public CasPrincipal(String username, Map<String, String> attributes, String pgt) {
        this.username = username;
        this.attributes = attributes == null
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, String>(attributes));
        this.proxyGrantingTicket = pgt;
    }

    public String username() { return username; }
    public Map<String, String> attributes() { return attributes; }
    public String proxyGrantingTicket() { return proxyGrantingTicket; }
    public boolean valid() { return username != null && !username.trim().isEmpty(); }
}
