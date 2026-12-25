package com.maxqiu.iotlab.server.dto;

import java.time.OffsetDateTime;

import org.springframework.format.annotation.DateTimeFormat;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * 查询同一点位的原始样本，时间必须带 UTC 标志或偏移量。
 *
 * @param from 开始时间，包含该时刻，精确到毫秒
 * @param to 结束时间，不含该时刻，精确到毫秒
 * @param page 页码，从 1 开始，默认 1
 * @param size 每页条数，范围 1 至 1000，默认 100
 */
public record PointHistoryQueryRequest(
        @NotNull(message = "开始时间不能为空") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
        @NotNull(message = "结束时间不能为空") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
        @Positive(message = "页码必须为正整数") Integer page,
        @Positive(message = "每页条数必须为正整数") @Max(value = 1000, message = "每页最多 1000 条") Integer size) {
    public PointHistoryQueryRequest {
        page = page == null ? 1 : page;
        size = size == null ? 100 : size;
    }
}
