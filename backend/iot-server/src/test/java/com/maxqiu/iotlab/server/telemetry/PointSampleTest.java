package com.maxqiu.iotlab.server.telemetry;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.maxqiu.iotlab.server.telemetry.PointSample.FailureType;
import com.maxqiu.iotlab.server.telemetry.PointSample.Quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PointSampleTest {
    @Test
    void preservesIdentityAndLocalMillisecondsWhenReconstructingASample() {
        UUID sampleId = UUID.randomUUID();
        LocalDateTime receivedAt = LocalDateTime.parse("2026-12-21T08:09:10.123987");
        PointSample sample = new PointSample(sampleId, 1, 101, BigDecimal.ZERO, "00 00",
                Quality.GOOD, receivedAt, null, null);
        assertEquals(sampleId, sample.sampleId());
        assertEquals(LocalDateTime.parse("2026-12-21T08:09:10.123"), sample.collectedAt());
        assertEquals(BigDecimal.ZERO, sample.value());
    }

    @Test
    void rejectsValuesThatContradictQuality() {
        LocalDateTime collectedAt = LocalDateTime.of(2026, 1, 1, 0, 0);
        assertThrows(IllegalArgumentException.class,
                () -> PointSample.good(1, 101, "220.5", "08 9D", collectedAt));
        assertThrows(IllegalArgumentException.class,
                () -> PointSample.bad(1, 101, null, collectedAt, FailureType.TIMEOUT, " "));
        assertThrows(IllegalArgumentException.class,
                () -> new PointSample(UUID.randomUUID(), 1, 101, false, null, Quality.BAD,
                        collectedAt, FailureType.COMMUNICATION, "断线"));
    }
}
