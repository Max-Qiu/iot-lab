package com.maxqiu.iotlab.server.telemetry;

import java.util.List;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 自动采集的交付入口，手动试读不写历史。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class TelemetryService implements PointSampleSink {
    private final HistoryBatchWriter historyWriter;
    private final RedisLatestValueStore latest;

    @Override
    public void accept(List<PointSample> samples) {
        log.debug("采集样本 {}", samples);
        historyWriter.enqueue(samples);
        try {
            latest.update(samples);
        } catch (RuntimeException exception) {
            log.error("Redis 最新值更新失败，本轮共 {} 条样本，历史写入独立处理", samples.size(), exception);
        }
    }
}
