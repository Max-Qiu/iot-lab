package com.maxqiu.iotlab.server.controller;

import java.util.List;

import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.maxqiu.iotlab.server.dto.PointHistoryQueryRequest;
import com.maxqiu.iotlab.server.service.TelemetryQueryService;
import com.maxqiu.iotlab.server.service.TelemetryQueryService.HistoryPage;
import com.maxqiu.iotlab.server.service.TelemetryQueryService.PointReading;
import com.maxqiu.iotlab.server.vo.PointHistoryPageVO;
import com.maxqiu.iotlab.server.vo.PointLatestVO;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class TelemetryController {
    private final TelemetryQueryService queries;

    /**
     * 查询设备各点位最新值
     * 保留最后有效读数和最近尝试的质量，查询时判断是否过期。
     *
     * @folder 数据管理/实时数据
     * @param id 设备 ID
     * @return 按点位 ID 升序排列的最新状态，包含尚无样本的点位
     */
    @GetMapping("/devices/{id}/latest")
    @Validated
    public List<PointLatestVO> latest(@PathVariable @Positive long id) {
        List<PointReading> readings = queries.latestForDevice(id);
        return readings.stream().map(PointLatestVO::from).toList();
    }

    /**
     * 分页查询点位历史
     * 按采集时间倒序返回原始样本，包含开始时刻，不含结束时刻。
     *
     * @folder 数据管理/历史数据
     * @param id 点位 ID
     * @param request 带时区的查询时间范围、页码和每页条数
     * @return 包含成功和失败样本的历史分页结果
     */
    @GetMapping("/points/{id}/history")
    @Validated
    public PointHistoryPageVO history(@PathVariable @Positive long id,
                                      @Valid @ModelAttribute PointHistoryQueryRequest request) {
        HistoryPage result = queries.historyForPoint(id, request);
        return PointHistoryPageVO.from(result);
    }
}
