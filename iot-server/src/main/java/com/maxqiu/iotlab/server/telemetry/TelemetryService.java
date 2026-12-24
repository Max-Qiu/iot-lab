package com.maxqiu.iotlab.server.telemetry;

import java.util.List;

import org.springframework.stereotype.Service;

import com.maxqiu.iotlab.server.service.AlarmEvaluationService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 自动采集的交付入口，手动试读不写历史。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class TelemetryService implements PointSampleSink {
    private final HistoryBatchWriter historyWriter;
    private final RedisLatestValueStore latest;
    private final AlarmEvaluationService alarms;

    @Override
    public void accept(List<PointSample> samples) {
        log.debug("采集样本 {}", samples);
        historyWriter.enqueue(samples);
        try {
            latest.update(samples);
        } catch (RuntimeException exception) {
            log.error("Redis 最新值更新失败，本轮共 {} 条样本，历史写入独立处理", samples.size(), exception);
        }
        try {
            alarms.evaluate(samples);
        } catch (RuntimeException exception) {
            log.error("告警判定失败，本轮共 {} 条样本，后续采集继续判定", samples.size(), exception);
        }
    }
}
