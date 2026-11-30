package com.omni.framework.mucp.auth;

/** 运行时凭证：由 CredentialVault 解析注入，toString/describe 永不泄露明文。 */
public final class Credential {

    public enum Type {
        PASSWORD, TOKEN, PRIVATE_KEY
    }

    private final String ref;
    private final Type type;
    private final String username;
    private final String secret;

    public Credential(String ref, Type type, String username, String secret) {
        this.ref = ref;
        this.type = type == null ? Type.PASSWORD : type;
        this.username = username;
        this.secret = secret;
    }

    public String getRef() {
        return ref;
    }

    public Type getType() {
        return type;
    }

    public String getUsername() {
        return username;
    }

    public String getSecret() {
        return secret;
    }

    public boolean hasSecret() {
        return secret != null && !secret.isEmpty();
    }

    /** 安全的日志描述：只输出引用、用户名与布尔标记。 */
    public String describe() {
        return "Credential{ref=" + ref + ", type=" + type
                + ", username=" + username + ", hasSecret=" + hasSecret() + "}";
    }

    @Override
    public String toString() {
        return describe();
    }
}
