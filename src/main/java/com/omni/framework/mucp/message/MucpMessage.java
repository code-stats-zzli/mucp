package com.omni.framework.mucp.message;

import com.omni.framework.mucp.util.Ids;
import com.omni.framework.mucp.util.JsonUtil;

/**
 * MUCP 控制面消息信封（schemas/mucp-message.schema.json）。
 * 消息类型格式：mucp.&lt;domain&gt;.&lt;action&gt;。
 */
public abstract class MucpMessage {

    private String type;
    private String requestId;
    private String timestamp;

    /** Jackson 反序列化所需。 */
    protected MucpMessage() {
    }

    protected MucpMessage(String type) {
        this.type = type;
        this.requestId = Ids.requestId();
        this.timestamp = Ids.nowIso();
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getRequestId() {
        return requestId;
    }

    public void setRequestId(String requestId) {
        this.requestId = requestId;
    }

    public String getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(String timestamp) {
        this.timestamp = timestamp;
    }

    public String toJson() {
        return JsonUtil.write(this);
    }
}
