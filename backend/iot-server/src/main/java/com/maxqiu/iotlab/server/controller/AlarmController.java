package com.maxqiu.iotlab.server.controller;

import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.maxqiu.iotlab.server.dto.AlarmAcknowledgeRequest;
import com.maxqiu.iotlab.server.dto.AlarmQueryRequest;
import com.maxqiu.iotlab.server.service.AlarmService;
import com.maxqiu.iotlab.server.service.AlarmService.AlarmPage;
import com.maxqiu.iotlab.server.vo.AlarmPageVO;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/alarms")
@RequiredArgsConstructor
public class AlarmController {
    private final AlarmService alarms;

    /**
     * 分页查询告警事件
     *
     * @folder 告警管理/事件查询
     * @param request 设备、点位、告警状态、确认状态及分页条件
     * @return 按触发时间和事件 ID 倒序排列的告警事件
     */
    @GetMapping
    public AlarmPageVO list(@Valid @ModelAttribute AlarmQueryRequest request) {
        AlarmPage result = alarms.query(request);
        return AlarmPageVO.from(result);
    }

    /**
     * 人工确认告警事件
     *
     * @folder 告警管理/人工确认
     * @param id 告警事件 ID
     * @param request 手工填写的确认人
     */
    @PostMapping("/{id}/acknowledge")
    @Validated
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void acknowledge(@PathVariable @Positive long id, @Valid @RequestBody AlarmAcknowledgeRequest request) {
        alarms.acknowledge(id, request.acknowledgedBy());
    }
}
