package com.maxqiu.iotlab.server.telemetry;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import com.maxqiu.iotlab.server.telemetry.LatestPointValue.Quality;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;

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
        LatestPointValue state = new LatestPointValue(null, false, 1000L, 1000L,
                PointSample.Quality.GOOD, null, null);
        assertThat(state.qualityAt(2000, 200)).isEqualTo(Quality.GOOD);
        assertThat(state.qualityAt(2001, 200)).isEqualTo(Quality.STALE);
        assertThat(state.qualityAt(1000, null)).isEqualTo(Quality.STALE);
        assertThat(state.qualityAt(1000, 0)).isEqualTo(Quality.STALE);
        assertThat(state.qualityAt(1000, Integer.MAX_VALUE)).isEqualTo(Quality.GOOD);
    }

    @Test
    void firstFailureHasNoInventedValue() {
        LatestPointValue state = new LatestPointValue(null, null, null, 1000L,
                PointSample.Quality.BAD, PointSample.FailureType.CONNECTION, "建连失败");
        assertThat(state.lastGoodValue()).isNull();
        assertThat(state.qualityAt(1000, 200)).isEqualTo(Quality.BAD);
        assertThat(state.qualityAt(2001, 200)).isEqualTo(Quality.STALE);
    }

    @Test
    void redisFailureDoesNotBlockHistoryOrSubsequentUpdates() {
        HistoryBatchWriter writer = mock(HistoryBatchWriter.class);
        RedisLatestValueStore latest = mock(RedisLatestValueStore.class);
        TelemetryService service = new TelemetryService(writer, latest);
        List<PointSample> first = List.of(PointSample.good(1, 101, true, "01", Instant.EPOCH));
        List<PointSample> second = List.of(PointSample.good(1, 101, false, "00", Instant.EPOCH.plusSeconds(1)));
        doThrow(new IllegalStateException("模拟 Redis 更新失败")).when(latest).update(first);
        service.accept(first);
        service.accept(second);
        InOrder order = inOrder(writer, latest);
        order.verify(writer).enqueue(first);
        order.verify(latest).update(first);
        order.verify(writer).enqueue(second);
        order.verify(latest).update(second);
    }
}
