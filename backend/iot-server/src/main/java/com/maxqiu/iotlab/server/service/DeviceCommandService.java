package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.maxqiu.iotlab.protocol.ProtocolException;
import com.maxqiu.iotlab.protocol.ProtocolException.Kind;
import com.maxqiu.iotlab.server.dto.DeviceCommandRequest;
import com.maxqiu.iotlab.server.entity.IotDeviceCommand;
import com.maxqiu.iotlab.server.entity.IotDeviceCommand.Status;
import com.maxqiu.iotlab.server.properties.ControlProperties;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceCommandService {
    private final ControlProperties control;
    private final IotDeviceCommandService audit;
    private final DeviceSessionManager sessions;
    private final SimulatorWritePolicy policy;
    private final TemperatureSetpointWriter writer;

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public IotDeviceCommand submit(long deviceId, String authorization, DeviceCommandRequest request) {
        IotDeviceCommand command = new IotDeviceCommand();
        command.setRequestedAt(LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS));
        command.setRequestId(request.requestId());
        command.setDeviceId(deviceId);
        command.setPointId(request.pointId());
        command.setTargetValue(request.targetValue());
        command.setRequestedBy(authenticate(authorization));
        if (command.getRequestedBy() == null) {
            throw deny(command, HttpStatus.UNAUTHORIZED, "缺少或无效的操作者凭据");
        }
        if (!control.isWritable()) {
            throw deny(command, HttpStatus.FORBIDDEN, "操作者没有模拟写入权限");
        }
        command.setStatus(Status.PENDING);
        try {
            audit.register(command);
        } catch (DuplicateKeyException duplicate) {
            return replay(command, duplicate);
        }

        Outcome outcome;
        try {
            outcome = sessions.executeCommand(deviceId, () -> execute(command));
        } catch (ProtocolException exception) {
            boolean failed = !exception.isWriteAcknowledged()
                    && (exception.getKind() == Kind.CONNECTION || exception.getKind() == Kind.DEVICE_RESPONSE);
            outcome = new Outcome(failed ? Status.FAILED : Status.UNKNOWN, exception.getMessage());
        } catch (RuntimeException exception) {
            log.error("命令 {} 处理异常，禁止自动重发", command.getRequestId(), exception);
            outcome = new Outcome(Status.UNKNOWN, "处理异常，请人工核实设备状态");
        }
        audit.complete(command, outcome.status(), outcome.response());
        return command;
    }

    private String authenticate(String authorization) {
        String username = control.getUsername();
        String token = control.getToken();
        if (username == null || username.isBlank() || username.length() > 100
                || token == null || token.isBlank() || authorization == null
                || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        byte[] supplied = authorization.substring(7).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), supplied) ? username : null;
    }

    private ResponseStatusException deny(IotDeviceCommand command, HttpStatus status, String reason) {
        command.setStatus(Status.REJECTED);
        command.setResponse(reason);
        command.setCompletedAt(command.getRequestedAt());
        try {
            audit.register(command);
        } catch (DuplicateKeyException ignored) {
            // 不向未授权调用者透露同一标识是否已存在，更不能返回原操作者的结果。
        }
        return new ResponseStatusException(status, reason);
    }

    private IotDeviceCommand replay(IotDeviceCommand command, DuplicateKeyException duplicate) {
        IotDeviceCommand existing = audit.getByRequestId(command.getRequestId());
        if (existing == null) {
            throw duplicate;
        }
        if (!command.getRequestedBy().equals(existing.getRequestedBy())
                || !command.getDeviceId().equals(existing.getDeviceId())
                || !command.getPointId().equals(existing.getPointId())
                || command.getTargetValue().compareTo(existing.getTargetValue()) != 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "请求标识已用于其他命令");
        }
        return existing;
    }

    private Outcome execute(IotDeviceCommand command) throws ProtocolException {
        int timeoutMs;
        try {
            timeoutMs = policy.validateAndGetTimeoutMs(command);
        } catch (IllegalArgumentException rejection) {
            return new Outcome(Status.REJECTED, rejection.getMessage());
        }
        BigDecimal actual = writer.writeAndVerify(command.getTargetValue(), timeoutMs);
        return new Outcome(Status.SUCCESS, "FC06 回显校验通过，FC03 读回 " + actual.toPlainString() + " ℃");
    }

    /**
     * @param status 待提交的命令终态
     * @param response 设备返回结果或未能完成的原因
     */
    private record Outcome(Status status, String response) {
    }
}
