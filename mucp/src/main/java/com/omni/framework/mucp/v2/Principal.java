package com.omni.framework.mucp.v2;

import com.omni.framework.mucp.auth.Credential;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 身份主体：v2 把"身份"从连接里抽出来，一个 Principal 可被多条 Lease 共享。
 *
 * <p>凭证只以引用形式存在：{@link #credentialRef()} 指向 CredentialVault，
 * 明文不进 SecurityContext、不进日志。需要提交凭证时由 AuthFlow 从仓库按引用取。</p>
 */
public final class Principal {

    private final String id;
    private final String name;
    private final String credentialRef;
    private final Credential credential;
    private final Map<String, String> attributes;

    public Principal(String id, String name, String credentialRef, Credential credential) {
        this(id, name, credentialRef, credential, Collections.<String, String>emptyMap());
    }

    public Principal(String id, String name, String credentialRef, Credential credential,
                     Map<String, String> attributes) {
        this.id = id;
        this.name = name;
        this.credentialRef = credentialRef;
        this.credential = credential;
        this.attributes = attributes == null
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, String>(attributes));
    }

    /** 从凭证快速构造：id 与 name 都取用户名。 */
    public static Principal of(String credentialRef, Credential credential) {
        String name = credential == null || credential.getUsername() == null
                ? "anonymous" : credential.getUsername();
        return new Principal(name, name, credentialRef, credential);
    }

    public String id() { return id; }
    public String name() { return name; }
    public String credentialRef() { return credentialRef; }

    /** 仅供 AuthFlow 在认证期使用；不要在会话/审计层暴露。 */
    public Credential credential() { return credential; }

    public Map<String, String> attributes() { return attributes; }
}
