package com.maxqiu.iotlab.server.telemetry;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.maxqiu.iotlab.server.telemetry.PointSample.FailureType;
import com.maxqiu.iotlab.server.telemetry.PointSample.Quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PointSampleTest {
    @Test
    void preservesIdentityAndUtcMillisecondsWhenReconstructingASample() {
        UUID sampleId = UUID.randomUUID();
        Instant receivedAt = Instant.parse("2026-12-21T08:09:10.123987Z");
        PointSample sample = new PointSample(sampleId, 1, 101, BigDecimal.ZERO, "00 00",
                Quality.GOOD, receivedAt, null, null);
        assertEquals(sampleId, sample.sampleId());
        assertEquals(Instant.parse("2026-12-21T08:09:10.123Z"), sample.collectedAt());
        assertEquals(BigDecimal.ZERO, sample.value());
    }

    @Test
    void rejectsValuesThatContradictQuality() {
        assertThrows(IllegalArgumentException.class,
                () -> PointSample.good(1, 101, "220.5", "08 9D", Instant.EPOCH));
        assertThrows(IllegalArgumentException.class,
                () -> PointSample.bad(1, 101, null, Instant.EPOCH, FailureType.TIMEOUT, " "));
        assertThrows(IllegalArgumentException.class,
                () -> new PointSample(UUID.randomUUID(), 1, 101, false, null, Quality.BAD,
                        Instant.EPOCH, FailureType.COMMUNICATION, "断线"));
    }
}
