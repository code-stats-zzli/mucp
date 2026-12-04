package com.omni.framework.mucp.auth;

import com.omni.framework.mucp.error.MucpException;

/**
 * 携带方式：把授权态放进请求。授权三个维度中的"值放哪里"。
 *
 * <p>默认实现按 {@link AuthScheme} 查表（Cookie / Bearer / Basic / API Key），覆盖常规站点。
 * 需要签名、多个头、query 参数时实现本接口，再由策略的
 * {@link AuthStrategy#carrier()} 交出去——连接器一行都不用改。</p>
 *
 * <p>一个方法，允许抛异常：签名失败、时间戳不可用这类问题必须能中断请求，
 * 而不是悄悄发出一个注定被拒的报文。</p>
 */
public interface AuthCarrier {

    void carry(AuthRequest request, AuthState state) throws MucpException;

    /** 默认携带方式：按方案查表，与内置五种方案一一对应。 */
    static AuthCarrier byScheme() {
        return SchemeCarrier.INSTANCE;
    }
}
