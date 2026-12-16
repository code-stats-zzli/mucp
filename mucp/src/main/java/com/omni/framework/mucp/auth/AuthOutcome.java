package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.error.MucpErrorCode;

/** verify 结果：成功、需要下一轮挑战、或失败。 */
public final class AuthOutcome {

    public enum Kind { AUTHENTICATED, CHALLENGE_AGAIN, FAILED }

    private final Kind kind;
    private final SecurityContext context;
    private final AuthChallenge nextChallenge;
    private final String errorCode;
    private final String message;

    private AuthOutcome(Kind kind, SecurityContext context, AuthChallenge nextChallenge,
                        String errorCode, String message) {
        this.kind = kind;
        this.context = context;
        this.nextChallenge = nextChallenge;
        this.errorCode = errorCode;
        this.message = message;
    }

    public static AuthOutcome authenticated(SecurityContext context) {
        return new AuthOutcome(Kind.AUTHENTICATED, context, null, null, null);
    }

    public static AuthOutcome challengeAgain(AuthChallenge next) {
        return new AuthOutcome(Kind.CHALLENGE_AGAIN, null, next, null, null);
    }

    public static AuthOutcome failed(MucpErrorCode code, String message) {
        return new AuthOutcome(Kind.FAILED, null, null, code == null ? "MUCP_AUTH_FAILED" : code.name(), message);
    }

    public static AuthOutcome failed(String code, String message) {
        return new AuthOutcome(Kind.FAILED, null, null, code, message);
    }

    public Kind kind() { return kind; }
    public SecurityContext context() { return context; }
    public AuthChallenge nextChallenge() { return nextChallenge; }
    public String errorCode() { return errorCode; }
    public String message() { return message; }
    public boolean success() { return kind == Kind.AUTHENTICATED; }
}
