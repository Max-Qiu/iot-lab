package com.maxqiu.iotlab.server.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.maxqiu.iotlab.server.dto.PointHistoryQueryRequest;
import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.entity.IotPoint;
import com.maxqiu.iotlab.server.telemetry.LatestPointValue;
import com.maxqiu.iotlab.server.telemetry.PointHistoryStore;
import com.maxqiu.iotlab.server.telemetry.PointSample;
import com.maxqiu.iotlab.server.telemetry.RedisLatestValueStore;

import lombok.RequiredArgsConstructor;

/** 查询时使用当前任务周期，同一设备的全部点位共用一次查询时刻。 */
@Service
@RequiredArgsConstructor
public class TelemetryQueryService {
    private final IotDeviceService devices;
    private final IotPointService points;
    private final IotCollectTaskService tasks;
    private final RedisLatestValueStore latest;
    private final PointHistoryStore history;

    public List<PointReading> latestForDevice(long deviceId) {
        return snapshot(deviceId).readings();
    }

    /** 推送使用同一份点位配置生成读数，避免配置变更时错配点位。 */
    public DeviceSnapshot snapshot(long deviceId) {
        try {
            return loadSnapshot(deviceId);
        } catch (DataAccessException exception) {
            if (exception.contains(CannotGetJdbcConnectionException.class)) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "采集配置存储暂不可用", exception);
            }
            throw exception;
        }
    }

    private DeviceSnapshot loadSnapshot(long deviceId) {
        IotDevice device = devices.requireDevice(deviceId);
        List<IotPoint> configured = points.listByDeviceId(deviceId);
        Map<Long, Integer> intervals = new HashMap<>();
        if (device.getEnabled() != null && device.getEnabled() == 1) {
            for (IotCollectTask task : tasks.listEnabledForDevice(deviceId)) {
                intervals.put(task.getId(), task.getIntervalMs());
            }
        }
        List<Long> pointIds = configured.stream().map(IotPoint::getId).toList();
        Map<Long, LatestPointValue> values;
        try {
            values = latest.read(deviceId, pointIds);
        } catch (DataAccessException exception) {
            // 读取失败与尚无样本含义不同，不能把存储故障呈现为点位没有数据。
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "最新值存储暂不可用", exception);
        }
        long nowMs = System.currentTimeMillis();
        List<PointReading> readings = new ArrayList<>();
        for (IotPoint point : configured) {
            LatestPointValue value = values.get(point.getId());
            Integer intervalMs = point.getEnabled() != null && point.getEnabled() == 1
                    ? intervals.get(point.getCollectTaskId())
                    : null;
            LatestPointValue.Quality quality = value == null ? null : value.qualityAt(nowMs, intervalMs);
            readings.add(new PointReading(point.getId(), point.getPointCode(), point.getPointName(), point.getUnit(),
                    value, quality));
        }
        return new DeviceSnapshot(device, configured, readings);
    }

    /**
     * 设备运行状态与点位快照。
     *
     * @param device 当前设备配置和通信状态
     * @param configured 全部点位配置，包含已停用的点位
     * @param readings 与点位配置一一对应的最新读数
     */
    public record DeviceSnapshot(IotDevice device, List<IotPoint> configured, List<PointReading> readings) {
    }

    /** 单次请求中的总条数和明细使用同一快照，避免并发入库造成两者不一致。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public HistoryPage historyForPoint(long pointId, PointHistoryQueryRequest request) {
        points.requirePoint(pointId);
        LocalDateTime from = request.from();
        LocalDateTime to = request.to();
        long offset = (request.page() - 1L) * request.size();
        long total = history.countByPoint(pointId, from, to);
        List<PointSample> records = offset >= total
                ? List.of()
                : history.findByPoint(pointId, from, to, offset, request.size());
        return new HistoryPage(request.page(), request.size(), total, records);
    }

    /**
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @param total 查询时间范围内的样本总数，包含失败记录
     * @param records 本页原始样本，按采集时间和历史主键降序排列
     */
    public record HistoryPage(int page, int size, long total, List<PointSample> records) {
    }

    /**
     * @param pointId 点位 ID
     * @param pointCode 点位编码
     * @param pointName 点位名称
     * @param unit 工程单位，可为空
     * @param latest 最近一次尝试及最后有效值，尚无样本时为空
     * @param quality 查询时的展示质量，尚无样本时为空
     */
    public record PointReading(long pointId, String pointCode, String pointName, String unit, LatestPointValue latest,
            LatestPointValue.Quality quality) {
    }
}
