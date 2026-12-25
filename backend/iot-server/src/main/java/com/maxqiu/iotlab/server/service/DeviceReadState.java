package com.maxqiu.iotlab.server.service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

import com.maxqiu.iotlab.protocol.ProtocolException;

import lombok.Getter;

/** 每次读取尝试独立记录。多个块按实际通信顺序处理，不能用点位排序推断最后一次响应。 */
@Getter
final class DeviceReadState {
    private static final int MAX_ERROR_LENGTH = 512;

    private LocalDateTime lastSeenAt;
    private LocalDateTime lastSuccessAt;
    private String lastError;

    void received(Instant receivedAt) {
        lastSeenAt = LocalDateTime.ofInstant(receivedAt.truncatedTo(ChronoUnit.MILLIS), ZoneOffset.UTC);
    }

    void decoded() {
        lastSuccessAt = lastSeenAt;
    }

    void failed(ProtocolException exception, Instant failedAt) {
        if (exception.getKind() == ProtocolException.Kind.DEVICE_RESPONSE) {
            // 合法异常帧也能证明设备有响应，异常码由点位质量或试读接口报告。
            received(failedAt);
        } else {
            String message = exception.getMessage();
            String error = message == null || message.isBlank()
                    ? exception.getKind().name() : exception.getKind().name() + " " + message;
            // MySQL VARCHAR 按字符计长，截断时不能拆开 UTF-16 代理对。
            lastError = error.codePointCount(0, error.length()) > MAX_ERROR_LENGTH
                    ? error.substring(0, error.offsetByCodePoints(0, MAX_ERROR_LENGTH)) : error;
        }
    }
}
