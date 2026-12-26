package com.maxqiu.iotlab.server.telemetry;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestConstructor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.maxqiu.iotlab.server.telemetry.PointSample.FailureType;
import com.maxqiu.iotlab.server.telemetry.PointSample.Quality;

import lombok.RequiredArgsConstructor;

import static org.assertj.core.api.Assertions.assertThat;

/** 独立使用随机设备 ID，仅清理测试创建的字段。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "iot.collection.enabled=false")
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@RequiredArgsConstructor
class RedisLatestValueIT {
    private static final LocalDateTime START = LocalDateTime.parse("2026-12-22T23:59:59.123");
    private static final long START_MS = START.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    private static final long POINT_ID = 9007199254740993L;
    private final long deviceId = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
    private final RedisLatestValueStore store;
    private final StringRedisTemplate redis;

    @AfterEach
    void cleanUp() {
        redis.opsForHash().delete(RedisKeys.deviceLatest(deviceId), Long.toString(POINT_ID), "102");
    }

    @Test
    void updatesLastGoodAndLastAttemptIndependently() {
        assertThat(RedisKeys.deviceLatest(deviceId)).isEqualTo("iot:device:" + deviceId + ":latest");
        assertThat(store.read(deviceId, List.of(POINT_ID))).isEmpty();
        PointSample failure = timeout(3);
        store.update(List.of(failure));
        LatestPointValue failed = read();
        assertThat(failed.lastGoodAtMs()).isNull();
        assertThat(failed.lastGoodValue()).isNull();
        assertThat(failed.lastQuality()).isEqualTo(Quality.BAD);

        BigDecimal precise = new BigDecimal("12345678901234567890.12345678901234567890123456789");
        PointSample late = voltage(2, precise);
        store.update(List.of(voltage(1, BigDecimal.ONE), late, voltage(0, BigDecimal.ZERO), failure));
        LatestPointValue state = read();
        assertThat(state.lastGoodValue()).isEqualTo(precise);
        assertThat(state.lastGoodAtMs()).isEqualTo(START_MS + 2);
        assertThat(state.lastAttemptAtMs()).isEqualTo(START_MS + 3);
        assertThat(state.lastQuality()).isEqualTo(Quality.BAD);
        assertThat(state.failureType()).isEqualTo(FailureType.TIMEOUT);
        assertThat(state.failureReason()).isEqualTo("等待响应超时");

        PointSample recovery = voltage(4, new BigDecimal("1.4E-45"));
        store.update(List.of(recovery, voltage(4, BigDecimal.ZERO), late, failure, recovery));
        LatestPointValue recovered = read();
        assertThat(recovered.lastGoodValue()).isEqualTo(recovery.value());
        assertThat(recovered.lastQuality()).isEqualTo(Quality.GOOD);
        assertThat(recovered.failureType()).isNull();
        assertThat(recovered.failureReason()).isNull();
        assertThat(recovered.lastAttemptAtMs()).isEqualTo(START_MS + 4);
    }

    @Test
    void keepsBooleanFalseAndMissingFieldsDistinct() {
        store.update(List.of(voltage(0, BigDecimal.ZERO), PointSample.good(deviceId, 102, false, "00", START)));
        Map<Long, LatestPointValue> values = store.read(deviceId, List.of(102L, 103L, POINT_ID));
        assertThat(values).containsOnlyKeys(102L, POINT_ID);
        assertThat(values.get(102L).lastGoodValue()).isEqualTo(false);
        assertThat(values.get(POINT_ID).lastGoodValue()).isEqualTo(BigDecimal.ZERO);
    }

    @Test
    void concurrentWritersCannotMoveEitherTimestampBackwards() throws Exception {
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<?> good = executor.submit(() -> {
                for (int index = 0; index < 20; index++) {
                    store.update(List.of(voltage(index, BigDecimal.valueOf(index))));
                }
            });
            Future<?> bad = executor.submit(() -> {
                for (int index = 20; index >= 0; index--) {
                    store.update(List.of(timeout(index)));
                }
            });
            good.get();
            bad.get();
        }
        LatestPointValue state = read();
        assertThat(state.lastGoodValue()).isEqualTo(BigDecimal.valueOf(19));
        assertThat(state.lastGoodAtMs()).isEqualTo(START_MS + 19);
        assertThat(state.lastAttemptAtMs()).isEqualTo(START_MS + 20);
        assertThat(state.lastQuality()).isEqualTo(Quality.BAD);
    }

    private LatestPointValue read() {
        return store.read(deviceId, List.of(POINT_ID)).get(POINT_ID);
    }

    private PointSample voltage(long elapsedMs, BigDecimal value) {
        return PointSample.good(deviceId, POINT_ID, value, null, START.plus(elapsedMs, ChronoUnit.MILLIS));
    }

    private PointSample timeout(long elapsedMs) {
        return PointSample.bad(deviceId, POINT_ID, null, START.plus(elapsedMs, ChronoUnit.MILLIS), FailureType.TIMEOUT,
                "等待响应超时");
    }
}
