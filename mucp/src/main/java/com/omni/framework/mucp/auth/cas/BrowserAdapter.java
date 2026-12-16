package com.omni.framework.mucp.auth.cas;

import java.util.Map;

/** 扩展点 4：JS 渲染登录页兜底。默认不引入浏览器依赖，opt-in 才启用。 */
public interface BrowserAdapter {

    String id();

    /**
     * 打开登录页，执行必要脚本，返回可直接 POST 的字段。
     *
     * @param loginUrl   登录页地址
     * @param seed       初始隐藏字段（可选）
     */
    LoginFields render(String loginUrl, Map<String, String> seed);
}
