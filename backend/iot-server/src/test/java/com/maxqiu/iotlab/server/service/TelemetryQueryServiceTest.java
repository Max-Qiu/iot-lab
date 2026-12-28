package com.maxqiu.iotlab.server.service;

import java.util.List;

import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.web.server.ResponseStatusException;

import org.junit.jupiter.api.Test;

import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.entity.IotPoint;
import com.maxqiu.iotlab.server.telemetry.PointHistoryStore;
import com.maxqiu.iotlab.server.telemetry.RedisLatestValueStore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TelemetryQueryServiceTest {
    @Test
    void reportsUnavailableConfigurationWhenDatabaseIsDisconnected() {
        IotDeviceService devices = mock(IotDeviceService.class);
        TelemetryQueryService service = new TelemetryQueryService(devices, mock(IotPointService.class),
                mock(IotCollectTaskService.class), mock(RedisLatestValueStore.class), mock(PointHistoryStore.class));
        CannotGetJdbcConnectionException failure = new CannotGetJdbcConnectionException("模拟 MySQL 中断");
        when(devices.requireDevice(1L)).thenThrow(failure);
        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> service.latestForDevice(1L));
        assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(error.getCause()).isSameAs(failure);
    }

    @Test
    void reportsUnavailableStorageInsteadOfMissingSamples() {
        IotDeviceService devices = mock(IotDeviceService.class);
        IotPointService points = mock(IotPointService.class);
        RedisLatestValueStore latest = mock(RedisLatestValueStore.class);
        TelemetryQueryService service = new TelemetryQueryService(devices, points, mock(IotCollectTaskService.class),
                latest, mock(PointHistoryStore.class));
        IotPoint point = new IotPoint();
        point.setId(101L);
        when(devices.requireDevice(1L)).thenReturn(new IotDevice());
        when(points.listByDeviceId(1L)).thenReturn(List.of(point));
        RedisConnectionFailureException failure = new RedisConnectionFailureException("模拟连接失败");
        when(latest.read(1L, List.of(101L))).thenThrow(failure);

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> service.latestForDevice(1L));
        assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(error.getCause()).isSameAs(failure);
    }
}
