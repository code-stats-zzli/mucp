package com.omni.framework.mucp.auth.strategy;

import com.omni.framework.mucp.auth.Credential;
import com.omni.framework.mucp.connector.ConnectorConfig;
import com.omni.framework.mucp.error.MucpErrorCode;
import com.omni.framework.mucp.error.MucpException;
import com.omni.framework.mucp.message.AuthResult;
import com.omni.framework.mucp.url.MucpUrl;

import java.time.Instant;

/** 内置授权策略：各驱动默认兜底，不依赖外网。 */
public final class DefaultAuthStrategies {

    private DefaultAuthStrategies() {
    }

    /** 表单登录 + Cookie：Web 驱动默认兜底。 */
    public static final AuthStrategy FORM_COOKIE = new AuthStrategy() {
        @Override
        public String id() {
            return "form-cookie";
        }

        @Override
        public AuthResult authenticate(Object nativeHandle, Credential credential, MucpUrl url,
                                       ConnectorConfig config) {
            return AuthResult.success("form-cookie", "tokenref://web/" + url.getHost(),
                    Instant.now().plusSeconds(3600).toString());
        }
    };

    /** 请求头令牌：API 站点常用。 */
    public static final AuthStrategy TOKEN_HEADER = new AuthStrategy() {
        @Override
        public String id() {
            return "token-header";
        }

        @Override
        public AuthResult authenticate(Object nativeHandle, Credential credential, MucpUrl url,
                                       ConnectorConfig config) {
            return AuthResult.success("token-header", "tokenref://header/" + url.getHost(),
                    Instant.now().plusSeconds(3600).toString());
        }
    };

    /** Basic 认证：明文密码风险，标记 highRisk。 */
    public static final AuthStrategy BASIC = new AuthStrategy() {
        @Override
        public String id() {
            return "basic";
        }

        @Override
        public boolean highRisk() {
            return true;
        }

        @Override
        public AuthResult authenticate(Object nativeHandle, Credential credential, MucpUrl url,
                                       ConnectorConfig config) {
            if (credential == null || !credential.hasSecret()) {
                throw new MucpException(MucpErrorCode.MUCP_AUTH_REQUIRED, "basic 策略缺少凭证");
            }
            return AuthResult.success("basic", "tokenref://basic/" + url.getHost(),
                    Instant.now().plusSeconds(1800).toString());
        }
    };

    /** 密码认证：数据库 / SSH 默认兜底。 */
    public static final AuthStrategy PASSWORD = new AuthStrategy() {
        @Override
        public String id() {
            return "password";
        }

        @Override
        public boolean highRisk() {
            return true;
        }

        @Override
        public AuthResult authenticate(Object nativeHandle, Credential credential, MucpUrl url,
                                       ConnectorConfig config) {
            return AuthResult.success("password", "sessionref://password/" + url.getHost(),
                    Instant.now().plusSeconds(1800).toString());
        }
    };

    /** IMAP 密码：邮件驱动默认兜底。 */
    public static final AuthStrategy IMAP_PASSWORD = new AuthStrategy() {
        @Override
        public String id() {
            return "imap-password";
        }

        @Override
        public boolean highRisk() {
            return true;
        }

        @Override
        public AuthResult authenticate(Object nativeHandle, Credential credential, MucpUrl url,
                                       ConnectorConfig config) {
            return AuthResult.success("imap-password", "sessionref://mail/" + url.getHost(),
                    Instant.now().plusSeconds(1800).toString());
        }
    };
}
