package com.omni.framework.mucp.message;

import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;

import java.util.regex.Pattern;

/** mucp.connect.request：接入请求，只携带凭证引用，绝不携带明文凭证。 */
public class ConnectRequest extends MucpMessage {

    private static final Pattern CREDENTIAL_REF = Pattern.compile("^[a-z][a-z0-9+.-]*://.+$");

    private String endpoint;
    private Integer port;
    private String credentialRef;
    private String preferredConnector;
    /** 端点 key：带上它时 host/port/驱动全部取解析结果，不必重复传。 */
    private String endpointKey;

    public ConnectRequest() {
        super("mucp.connect.request");
    }

    public ConnectRequest(String endpoint, Integer port, String credentialRef, String preferredConnector) {
        this();
        this.endpoint = endpoint;
        this.port = port;
        this.credentialRef = credentialRef;
        this.preferredConnector = preferredConnector;
    }

    /** 边界校验：MUST NOT 在消息中传明文密码。 */
    public void validate() {
        if (endpointKey == null || endpointKey.trim().isEmpty()) {
            if (endpoint == null || endpoint.trim().isEmpty()) {
                throw MucpException.of(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                        "endpoint 不能为空", getRequestId());
            }
            if (port == null || port < 1 || port > 65535) {
                throw MucpException.of(MucpErrorCode.MUCP_EP_NOT_REACHABLE,
                        "port 必须在 1-65535 之间", getRequestId());
            }
        }
        if (credentialRef != null && !CREDENTIAL_REF.matcher(credentialRef).matches()) {
            throw MucpException.of(MucpErrorCode.MUCP_AUTH_REQUIRED,
                    "credentialRef 必须是凭证 URI 引用（如 vault://prod/mysql_ro），不得传明文凭证",
                    getRequestId());
        }
    }

    public String getEndpointKey() {
        return endpointKey;
    }

    public void setEndpointKey(String endpointKey) {
        this.endpointKey = endpointKey;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public Integer getPort() {
        return port;
    }

    public void setPort(Integer port) {
        this.port = port;
    }

    public String getCredentialRef() {
        return credentialRef;
    }

    public void setCredentialRef(String credentialRef) {
        this.credentialRef = credentialRef;
    }

    public String getPreferredConnector() {
        return preferredConnector;
    }

    public void setPreferredConnector(String preferredConnector) {
        this.preferredConnector = preferredConnector;
    }
}
