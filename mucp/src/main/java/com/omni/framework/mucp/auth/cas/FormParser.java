package com.omni.framework.mucp.auth.cas;

/** 扩展点 1：从登录页 HTML 提取可提交字段。默认实现是零依赖正则版。 */
public interface FormParser {

    String id();

    /**
     * 解析登录页。
     *
     * @param html        登录页 HTML
     * @param pageUrl     登录页地址（用于补全相对 action）
     * @param captchaHint 配置的验证码输入字段名提示，可为 null
     */
    LoginFields parse(String html, String pageUrl, String captchaHint);
}
