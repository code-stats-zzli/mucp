package com.omni.framework.mucp.auth.cas;

/** 扩展点 2：校验 service ticket，换出用户身份。 */
public interface TicketValidator {

    String id();

    /**
     * 校验 ticket。
     *
     * @param ticket      ST-xxx 一次性票据
     * @param serviceUrl  登录时提交的 service 回调地址（必须与校验时一致）
     * @return 用户身份；校验失败返回 null 或抛异常
     */
    CasPrincipal validate(String ticket, String serviceUrl);
}
