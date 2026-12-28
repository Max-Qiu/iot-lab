package com.maxqiu.iotlab.server.telemetry;

import java.util.List;
import java.util.concurrent.TimeUnit;

import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.maxqiu.iotlab.server.service.AlarmEvaluationService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 自动采集的交付入口，手动试读不写历史。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class TelemetryService implements PointSampleSink {
    private static final Logger METRICS = LoggerFactory.getLogger("iot.metrics");
    private static final long PAUSE_NANOS = TimeUnit.SECONDS.toNanos(1);

    private final HistoryBatchWriter historyWriter;
    private final RedisLatestValueStore latest;
    private final AlarmEvaluationService alarms;
    private RedisMode redisMode = RedisMode.NORMAL;
    private long probeAfterNanos;

    @Override
    public void accept(List<PointSample> samples) {
        log.debug("采集样本 {}", samples);
        historyWriter.enqueue(samples);
        updateLatest(samples);
        try {
            alarms.evaluate(samples);
        } catch (RuntimeException exception) {
            log.error("告警判定失败，本轮共 {} 条样本，后续采集继续判定", samples.size(), exception);
        }
    }

    private void updateLatest(List<PointSample> samples) {
        RedisMode mode = reserveWrite();
        if (mode == RedisMode.PAUSED) {
            METRICS.debug("存储指标,REDIS_SKIPPED,{}", samples.size());
            return;
        }
        try {
            latest.update(samples);
            if (mode == RedisMode.PROBING) {
                synchronized (this) {
                    redisMode = RedisMode.NORMAL;
                }
                log.info("Redis 最新值写入恢复，后续按采集周期刷新");
            }
        } catch (RuntimeException exception) {
            if (exception instanceof DataAccessException || mode == RedisMode.PROBING) {
                synchronized (this) {
                    if (redisMode == mode) {
                        redisMode = RedisMode.PAUSED;
                        probeAfterNanos = System.nanoTime() + PAUSE_NANOS;
                    }
                }
            }
            METRICS.debug("存储指标,REDIS_FAILED,{}", samples.size());
            log.error("Redis 最新值更新失败，本轮共 {} 条样本，历史写入独立处理", samples.size(), exception);
        }
    }

    /** 不在锁内访问 Redis。暂停结束后只让一批新数据探测，旧读数不排队重发。 */
    private synchronized RedisMode reserveWrite() {
        if (redisMode == RedisMode.NORMAL) {
            return RedisMode.NORMAL;
        }
        if (redisMode == RedisMode.PAUSED && System.nanoTime() - probeAfterNanos >= 0) {
            redisMode = RedisMode.PROBING;
            return RedisMode.PROBING;
        }
        return RedisMode.PAUSED;
    }

    private enum RedisMode {
        NORMAL, PAUSED, PROBING
    }
}
