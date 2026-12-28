package com.maxqiu.iotlab.server.telemetry;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.springframework.dao.QueryTimeoutException;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import com.maxqiu.iotlab.server.service.AlarmEvaluationService;
import com.maxqiu.iotlab.server.telemetry.LatestPointValue.Quality;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class LatestPointValueTest {
    @Test
    void failedAttemptsCannotRefreshLastGoodValue() {
        LatestPointValue state = new LatestPointValue(new BigDecimal("220.5"), null, 1000L, 5900L,
                PointSample.Quality.BAD, PointSample.FailureType.TIMEOUT, "响应超时");
        assertThat(state.qualityAt(6000, 1000)).isEqualTo(Quality.BAD);
        assertThat(state.qualityAt(6001, 1000)).isEqualTo(Quality.STALE);
        assertThat(state.qualityAt(6001, 2000)).isEqualTo(Quality.BAD);
        assertThat(state.lastQuality()).isEqualTo(PointSample.Quality.BAD);
    }

    @Test
    void staleWithoutFurtherAttemptsOrActiveTask() {
        LatestPointValue state = new LatestPointValue(null, false, 1000L, 1000L, PointSample.Quality.GOOD, null, null);
        assertThat(state.qualityAt(2000, 200)).isEqualTo(Quality.GOOD);
        assertThat(state.qualityAt(2001, 200)).isEqualTo(Quality.STALE);
        assertThat(state.qualityAt(1000, null)).isEqualTo(Quality.STALE);
        assertThat(state.qualityAt(1000, 0)).isEqualTo(Quality.STALE);
        assertThat(state.qualityAt(1000, Integer.MAX_VALUE)).isEqualTo(Quality.GOOD);
    }

    @Test
    void firstFailureHasNoInventedValue() {
        LatestPointValue state = new LatestPointValue(null, null, null, 1000L, PointSample.Quality.BAD,
                PointSample.FailureType.CONNECTION, "建连失败");
        assertThat(state.lastGoodValue()).isNull();
        assertThat(state.qualityAt(1000, 200)).isEqualTo(Quality.BAD);
        assertThat(state.qualityAt(2001, 200)).isEqualTo(Quality.STALE);
    }

    @Test
    void redisTimeoutSkipsCacheOnlyAndNextFreshProbeRestoresWrites() {
        HistoryBatchWriter writer = mock(HistoryBatchWriter.class);
        RedisLatestValueStore latest = mock(RedisLatestValueStore.class);
        AlarmEvaluationService alarms = mock(AlarmEvaluationService.class);
        TelemetryService service = new TelemetryService(writer, latest, alarms);
        List<PointSample> first = List.of(PointSample.good(1, 101, true, "01", LocalDateTime.now()));
        List<PointSample> next = List.of(PointSample.good(1, 101, false, "00", LocalDateTime.now()));
        doThrow(new QueryTimeoutException("Redis 超时")).when(latest).update(first);
        service.accept(first);
        service.accept(next);
        verify(writer, times(2)).enqueue(anyList());
        verify(alarms, times(2)).evaluate(anyList());
        verify(latest).update(anyList());
        await().atMost(3, TimeUnit.SECONDS).untilAsserted(() -> {
            service.accept(next);
            verify(latest).update(next);
        });
        service.accept(next);
        verify(latest, times(2)).update(next);
        verify(latest).update(first);
    }

    @Test
    void redisAndAlarmFailuresDoNotInterruptOtherDeliveries() {
        HistoryBatchWriter writer = mock(HistoryBatchWriter.class);
        RedisLatestValueStore latest = mock(RedisLatestValueStore.class);
        AlarmEvaluationService alarms = mock(AlarmEvaluationService.class);
        TelemetryService service = new TelemetryService(writer, latest, alarms);
        LocalDateTime collectedAt = LocalDateTime.of(2026, 1, 1, 0, 0);
        List<PointSample> first = List.of(PointSample.good(1, 101, BigDecimal.ONE, "00 01", collectedAt));
        List<PointSample> second = List
                .of(PointSample.good(1, 101, BigDecimal.ZERO, "00 00", collectedAt.plusSeconds(1)));
        doThrow(new IllegalStateException("模拟 Redis 更新失败")).when(latest).update(first);
        doThrow(new IllegalStateException("模拟告警判定失败")).when(alarms).evaluate(first);
        service.accept(first);
        service.accept(second);
        InOrder order = inOrder(writer, latest, alarms);
        order.verify(writer).enqueue(first);
        order.verify(latest).update(first);
        order.verify(alarms).evaluate(first);
        order.verify(writer).enqueue(second);
        order.verify(latest).update(second);
        order.verify(alarms).evaluate(second);
    }
}
