package com.omni.framework.mucp.catalog;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * MUCP 驱动自声明：驱动身份写在类上，配置为空也能被注册表发现。
 *
 * <p>必须声明 id 与 connector——id 与类名都唯一，connector 是定义时写死的绑定；
 * 未标注本注解的驱动实现不会被注册，标注了但 connector 不存在则启动失败。</p>
 *
 * <p>配置侧 {@code mucpDrivers} 用同 id 覆盖这里声明的实现、默认标记或加载来源。</p>
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface MucpDriverBinding {

    /** 驱动 id，全局唯一，配置与端点用它引用。 */
    String id();

    /** 所属连接器 id，必须与目录中已存在的连接器一致。 */
    String connector();

    /** 是否该连接器的默认驱动；同一连接器最多一个。 */
    boolean defaultDriver() default false;
}
