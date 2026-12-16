package com.omni.framework.mucp.v2;

/** 认证挑战类型：决定调用方要做什么。 */
public enum ChallengeType {
    /** 无需用户参与（v1 单步流、CAS 自动化主路径）。 */
    NONE,
    /** 跳转到外部 IdP / CAS 登录页。 */
    REDIRECT,
    /** 图形验证码。 */
    IMAGE_CAPTCHA,
    /** 短信验证码。 */
    SMS_OTP,
    /** 邮件验证码。 */
    EMAIL_OTP,
    /** 滑块 / 行为验证。 */
    SLIDER,
    /** 多因子（TOTP / 推送）。 */
    MFA,
    /** 客户端证书。 */
    CLIENT_CERT
}
