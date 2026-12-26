package com.maxqiu.iotlab.server.telemetry;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import tools.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;

/** 每台设备一个 Hash。按点位 ID 存储，修改点位编码不会改变样本归属。 */
@Component
@RequiredArgsConstructor
public class RedisLatestValueStore {
    private static final RedisScript<Long> UPDATE = RedisScript.of(
            new ClassPathResource("redis/update-latest.lua"), Long.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper json;

    public void update(List<PointSample> samples) {
        Map<Long, List<PointSample>> byDevice = samples.stream().collect(Collectors.groupingBy(PointSample::deviceId));
        byDevice.forEach(this::updateDevice);
    }

    private void updateDevice(long deviceId, List<PointSample> samples) {
        ZoneId zone = ZoneId.systemDefault();
        List<String> args = new ArrayList<>();
        for (PointSample sample : samples) {
            args.add(Long.toString(sample.pointId()));
            long collectedAtMs = sample.collectedAt().atZone(zone).toInstant().toEpochMilli();
            args.add(Long.toString(collectedAtMs));
            args.add(sample.quality().name());
            args.add(sample.value() == null ? "" : sample.value().toString());
            args.add(sample.failureType() == null ? "" : sample.failureType().name());
            args.add(sample.failureReason() == null ? "" : sample.failureReason());
        }
        redis.execute(UPDATE, List.of(RedisKeys.deviceLatest(deviceId)), args.toArray());
    }

    /** 只读取当前设备配置的点位，跳过尚无样本的字段。 */
    public Map<Long, LatestPointValue> read(long deviceId, List<Long> pointIds) {
        if (pointIds.isEmpty()) {
            return Map.of();
        }
        HashOperations<String, String, String> hashes = redis.opsForHash();
        List<String> fields = pointIds.stream().map(String::valueOf).toList();
        List<String> values = hashes.multiGet(RedisKeys.deviceLatest(deviceId), fields);
        Map<Long, LatestPointValue> result = new HashMap<>();
        for (int index = 0; index < pointIds.size(); index++) {
            String value = values.get(index);
            if (value != null) {
                result.put(pointIds.get(index), json.readValue(value, LatestPointValue.class));
            }
        }
        return result;
    }
}
