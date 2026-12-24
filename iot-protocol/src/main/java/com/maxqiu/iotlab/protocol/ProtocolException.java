package com.maxqiu.iotlab.protocol;

import java.io.Serial;

/** 协议层向调用方报告的失败类型。保留底层异常用于排查，提示信息不包含设备连接参数。 */
public final class ProtocolException extends Exception {
    @Serial
    private static final long serialVersionUID = 1L;

    /** 设备明确返回异常与未收到有效响应需要采用不同的恢复策略。 */
    public enum Kind {
        CONNECTION, TIMEOUT, DEVICE_RESPONSE, INVALID_RESPONSE, COMMUNICATION
    }

    private final Kind kind;
    private final boolean writeAcknowledged;

    public ProtocolException(Kind kind, String message, Throwable cause) {
        this(kind, message, cause, false);
    }

    ProtocolException(Kind kind, String message, Throwable cause, boolean writeAcknowledged) {
        super(message, cause);
        this.kind = kind;
        this.writeAcknowledged = writeAcknowledged;
    }

    /** FC06 已回显后，FC03 返回的设备异常不能当成对写请求的拒绝。 */
    public boolean isWriteAcknowledged() {
        return writeAcknowledged;
    }

    public Kind getKind() {
        return kind;
    }
}
