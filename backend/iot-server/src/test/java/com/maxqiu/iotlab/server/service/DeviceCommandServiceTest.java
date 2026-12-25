package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import org.junit.jupiter.api.Test;

import com.maxqiu.iotlab.server.dto.DeviceCommandRequest;
import com.maxqiu.iotlab.server.entity.IotDeviceCommand;
import com.maxqiu.iotlab.server.properties.ControlProperties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class DeviceCommandServiceTest {
    private static final DeviceCommandRequest REQUEST = new DeviceCommandRequest("test", 660012L, BigDecimal.TEN);
    private final ControlProperties control = new ControlProperties();
    private final IotDeviceCommandService audit = mock(IotDeviceCommandService.class);
    private final DeviceSessionManager sessions = mock(DeviceSessionManager.class);
    private final SimulatorWritePolicy policy = mock(SimulatorWritePolicy.class);
    private final TemperatureSetpointWriter writer = mock(TemperatureSetpointWriter.class);
    private final DeviceCommandService service = new DeviceCommandService(control, audit, sessions, policy, writer);

    @Test
    void requiresExplicitCredentialsEvenWhenPermissionIsEnabled() {
        control.setWritable(true);
        assertDenied(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void validTokenHasNoWritePermissionByDefault() {
        control.setUsername("operator");
        control.setToken("test");
        assertDenied(HttpStatus.FORBIDDEN);
    }

    @Test
    void doesNotDispatchWhenReservationCannotCommit() {
        control.setUsername("operator");
        control.setToken("test");
        control.setWritable(true);
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("审计库不可用");
        doThrow(failure).when(audit).register(any(IotDeviceCommand.class));
        assertThatThrownBy(() -> service.submit(66001, "Bearer test", REQUEST)).isSameAs(failure);
        verifyNoInteractions(sessions, policy, writer);
    }

    private void assertDenied(HttpStatus expected) {
        assertThatThrownBy(() -> service.submit(66001, "Bearer test", REQUEST))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        (ResponseStatusException failure) -> assertThat(failure.getStatusCode()).isEqualTo(expected));
        verify(audit).register(any(IotDeviceCommand.class));
        verifyNoInteractions(sessions, policy, writer);
    }
}
