package com.maxqiu.iotlab.server.exception;

import java.util.stream.Collectors;

import org.springframework.http.HttpHeaders;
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

import com.maxqiu.iotlab.protocol.ProtocolException;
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
        if (field.isBindingFailure()) {
            return switch (field.getField()) {
                case "from", "to" -> field.getField() + " 请使用北京时间，格式为 yyyy-MM-dd HH:mm:ss.SSS";
                case "page", "size" -> field.getField() + " 必须为整数";
                default -> field.getField() + " 格式错误";
            };
        }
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

    @ExceptionHandler(ProtocolException.class)
    ResponseEntity<ApiErrorVO> protocolError(ProtocolException exception) {
        HttpStatus status = exception.getKind() == ProtocolException.Kind.TIMEOUT
                ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.BAD_GATEWAY;
        return error(status, exception.getMessage());
    }

    private ResponseEntity<ApiErrorVO> error(HttpStatus status, String message) {
        ResponseEntity.BodyBuilder response = ResponseEntity.status(status);
        if (status == HttpStatus.UNAUTHORIZED) {
            response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        return response.body(new ApiErrorVO(status.value(), message));
    }
}
