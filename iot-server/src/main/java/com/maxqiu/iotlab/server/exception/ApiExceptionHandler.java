package com.maxqiu.iotlab.server.exception;

import java.net.SocketTimeoutException;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

import com.digitalpetri.modbus.exceptions.ModbusException;
import com.digitalpetri.modbus.exceptions.ModbusResponseException;
import com.digitalpetri.modbus.exceptions.ModbusTimeoutException;
import io.netty.channel.ConnectTimeoutException;

import com.maxqiu.iotlab.server.vo.ApiErrorVO;

@RestControllerAdvice
public class ApiExceptionHandler {
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiErrorVO> validation(MethodArgumentNotValidException exception) {
        String message = exception.getBindingResult().getFieldErrors().stream()
                .map(this::fieldMessage)
                .collect(Collectors.joining("，"));
        return error(HttpStatus.BAD_REQUEST, message);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    ResponseEntity<ApiErrorVO> methodValidation(HandlerMethodValidationException exception) {
        // 同一个接口同时校验路径和请求体时，Spring MVC 可能将两类错误一起交给方法校验处理。
        String message = exception.getAllErrors().stream()
                .map(error -> error instanceof FieldError field ? fieldMessage(field) : "路径中的 ID 必须为正整数")
                .collect(Collectors.joining("，"));
        return error(HttpStatus.BAD_REQUEST, message);
    }

    private String fieldMessage(FieldError field) {
        return field.getField() + " " + field.getDefaultMessage();
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ApiErrorVO> malformedRequest() {
        return error(HttpStatus.BAD_REQUEST, "请检查请求格式、字段类型和路径参数");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<ApiErrorVO> invalidSetting(IllegalArgumentException exception) {
        return error(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<ApiErrorVO> businessError(ResponseStatusException exception) {
        return error(HttpStatus.valueOf(exception.getStatusCode().value()), exception.getReason());
    }

    @ExceptionHandler(ModbusException.class)
    ResponseEntity<ApiErrorVO> modbusError(ModbusException exception) {
        // 客户端可能把建连失败或超时包装在 ModbusExecutionException 中。
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof ModbusResponseException response) {
                return error(HttpStatus.BAD_GATEWAY, "设备异常响应，功能码 FC%02X，异常码 0x%02X"
                        .formatted(response.getFunctionCode() & 0x7F, response.getExceptionCode()));
            }
            if (cause instanceof ModbusTimeoutException || cause instanceof TimeoutException
                    || cause instanceof SocketTimeoutException || cause instanceof ConnectTimeoutException) {
                return error(HttpStatus.GATEWAY_TIMEOUT, "Modbus 连接或读取超时");
            }
        }
        return error(HttpStatus.BAD_GATEWAY, "Modbus 连接或通信失败，请检查设备地址、端口和模拟器状态");
    }

    private ResponseEntity<ApiErrorVO> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(new ApiErrorVO(status.value(), message));
    }
}
