package com.maxqiu.iotlab.server.vo;

import java.util.List;

import com.maxqiu.iotlab.server.service.TelemetryQueryService.HistoryPage;

/**
 * 点位历史分页响应。
 *
 * @param page 页码，从 1 开始
 * @param size 每页条数
 * @param total 查询时间范围内的样本总数，包含失败记录
 * @param records 本页样本，超出末页时为空列表
 */
public record PointHistoryPageVO(int page, int size, long total, List<PointHistoryVO> records) {
    public static PointHistoryPageVO from(HistoryPage result) {
        List<PointHistoryVO> records = result.records().stream().map(PointHistoryVO::from).toList();
        return new PointHistoryPageVO(result.page(), result.size(), result.total(), records);
    }
}
