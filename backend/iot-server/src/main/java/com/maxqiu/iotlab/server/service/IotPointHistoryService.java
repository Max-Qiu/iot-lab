package com.maxqiu.iotlab.server.service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.springframework.stereotype.Service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;

import org.apache.ibatis.session.ResultContext;

import com.maxqiu.iotlab.server.entity.IotPointHistory;
import com.maxqiu.iotlab.server.mapper.IotPointHistoryMapper;
import com.maxqiu.iotlab.server.telemetry.PointHistoryStore;
import com.maxqiu.iotlab.server.telemetry.PointMinuteStats;
import com.maxqiu.iotlab.server.telemetry.PointSample;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class IotPointHistoryService extends ServiceImpl<IotPointHistoryMapper, IotPointHistory>
        implements PointHistoryStore {
    @Override
    public void writeBatch(List<PointSample> samples) {
        if (samples.isEmpty()) {
            return;
        }
        List<IotPointHistory> rows = samples.stream().map(IotPointHistory::from).toList();
        baseMapper.insertSamples(rows);
    }

    @Override
    public List<PointSample> findByPoint(long pointId, Instant from, Instant to, long offset, int limit) {
        if (offset < 0 || limit <= 0) {
            throw new IllegalArgumentException("查询条数必须为正数，偏移量不能为负数");
        }
        LambdaQueryWrapper<IotPointHistory> query = pointRange(pointId, from, to);
        query.orderByDesc(IotPointHistory::getCollectedAt);
        query.orderByDesc(IotPointHistory::getId);
        query.last("LIMIT " + limit + " OFFSET " + offset);
        return list(query).stream().map(IotPointHistory::toSample).toList();
    }

    @Override
    public long countByPoint(long pointId, Instant from, Instant to) {
        LambdaQueryWrapper<IotPointHistory> query = pointRange(pointId, from, to);
        return count(query);
    }

    @Override
    public List<PointMinuteStats> summarizeByMinute(long pointId, Instant from, Instant to) {
        LambdaQueryWrapper<IotPointHistory> query = pointRange(pointId, from, to);
        query.eq(IotPointHistory::getQuality, PointSample.Quality.GOOD);
        query.and((LambdaQueryWrapper<IotPointHistory> numeric) -> {
            numeric.isNotNull(IotPointHistory::getNumericValue);
            numeric.or();
            numeric.isNotNull(IotPointHistory::getNumericText);
        });
        query.orderByAsc(IotPointHistory::getCollectedAt);
        MinuteAccumulator accumulator = new MinuteAccumulator();
        baseMapper.scanNumbers(query, (ResultContext<? extends IotPointHistory> context) -> {
            IotPointHistory row = context.getResultObject();
            accumulator.add(row.getCollectedAt().toInstant(ZoneOffset.UTC), row.engineeringNumber());
        });
        return accumulator.finish();
    }

    private LambdaQueryWrapper<IotPointHistory> pointRange(long pointId, Instant from, Instant to) {
        if (pointId <= 0) {
            throw new IllegalArgumentException("点位 ID 必须为正数");
        }
        if (from == null || to == null || !from.isBefore(to)) {
            throw new IllegalArgumentException("必须提供时间范围，且开始时间应早于结束时间");
        }
        if (from.getNano() % 1_000_000 != 0 || to.getNano() % 1_000_000 != 0) {
            throw new IllegalArgumentException("历史查询时间精度不能超过毫秒");
        }
        if (from.atOffset(ZoneOffset.UTC).getYear() < 1000 || to.atOffset(ZoneOffset.UTC).getYear() > 9999) {
            throw new IllegalArgumentException("历史查询的 UTC 年份必须在 1000 至 9999 之间");
        }
        LambdaQueryWrapper<IotPointHistory> query = new LambdaQueryWrapper<>();
        query.eq(IotPointHistory::getPointId, pointId);
        query.ge(IotPointHistory::getCollectedAt, LocalDateTime.ofInstant(from, ZoneOffset.UTC));
        query.lt(IotPointHistory::getCollectedAt, LocalDateTime.ofInstant(to, ZoneOffset.UTC));
        return query;
    }
}
