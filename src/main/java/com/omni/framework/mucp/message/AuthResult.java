package com.omni.framework.mucp.message;

/** 认证结果：只返回会话级 token 的引用，绝不回传凭证原文。 */
public class AuthResult {

    private boolean success;
    private String authScheme;
    private String tokenRef;
    private String expiresAt;
    private String message;

    public AuthResult() {
    }

    private AuthResult(boolean success, String authScheme, String tokenRef, String expiresAt, String message) {
        this.success = success;
        this.authScheme = authScheme;
        this.tokenRef = tokenRef;
        this.expiresAt = expiresAt;
        this.message = message;
    }

    public static AuthResult success(String authScheme, String tokenRef, String expiresAt) {
        return new AuthResult(true, authScheme, tokenRef, expiresAt, "认证成功");
    }

    public static AuthResult success(String authScheme, String tokenRef) {
        return new AuthResult(true, authScheme, tokenRef, null, "认证成功");
    }

    public static AuthResult failure(String message) {
        return new AuthResult(false, null, null, null, message);
    }

    public boolean isSuccess() {
        return success;
    }

    public void setSuccess(boolean success) {
        this.success = success;
    }

    public String getAuthScheme() {
        return authScheme;
    }

    public void setAuthScheme(String authScheme) {
        this.authScheme = authScheme;
    }

    public String getTokenRef() {
        return tokenRef;
    }

    public void setTokenRef(String tokenRef) {
        this.tokenRef = tokenRef;
    }

    public String getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(String expiresAt) {
        this.expiresAt = expiresAt;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }
}
