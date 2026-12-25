package com.maxqiu.iotlab.server.controller;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.maxqiu.iotlab.server.dto.DeviceCommandRequest;
import com.maxqiu.iotlab.server.entity.IotDeviceCommand;
import com.maxqiu.iotlab.server.service.DeviceCommandService;
import com.maxqiu.iotlab.server.vo.DeviceCommandVO;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class DeviceCommandController {
    private final DeviceCommandService commands;

    /**
     * 提交模拟温控器设定值命令
     *
     * @folder 设备管理/受控写入
     * @param id 设备 ID
     * @param authorization 操作者的 Bearer 凭据，缺失时拒绝并审计
     * @param request 请求标识、点位 ID 和目标温度
     * @return 本次命令或同一请求的已有处理结果
     */
    @PostMapping("/api/devices/{id}/commands")
    @Validated
    public ResponseEntity<DeviceCommandVO> submit(@PathVariable @Positive long id,
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @Valid @RequestBody DeviceCommandRequest request) {
        IotDeviceCommand command = commands.submit(id, authorization, request);
        HttpStatus status = switch (command.getStatus()) {
            case SUCCESS -> HttpStatus.OK;
            case PENDING -> HttpStatus.ACCEPTED;
            case REJECTED -> HttpStatus.UNPROCESSABLE_CONTENT;
            case FAILED, UNKNOWN -> HttpStatus.BAD_GATEWAY;
        };
        return ResponseEntity.status(status).body(DeviceCommandVO.from(command));
    }
}
