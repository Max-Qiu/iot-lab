package com.maxqiu.iotlab.server.controller;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.maxqiu.iotlab.server.exception.ApiExceptionHandler;
import com.maxqiu.iotlab.server.service.DeviceCommandService;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DeviceCommandControllerTest {
    private final DeviceCommandService commands = mock(DeviceCommandService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new DeviceCommandController(commands))
            .setControllerAdvice(new ApiExceptionHandler()).build();

    @ParameterizedTest
    @ValueSource(strings = {"", "{}", "{\"requestId\":\"bad id\",\"pointId\":1,\"targetValue\":30}",
            "{\"requestId\":\"a\",\"pointId\":0,\"targetValue\":30}",
            "{\"requestId\":\"a\",\"pointId\":660012.5,\"targetValue\":30}",
            "{\"requestId\":\"a\",\"pointId\":1,\"targetValue\":1e36}",
            "{\"requestId\":\"a\",\"pointId\":1,\"targetValue\":1e-31}",
            "{\"requestId\":\"a\",\"pointId\":1}"})
    void rejectsMalformedCommandsBeforeRegistration(String body) throws Exception {
        mvc.perform(post("/api/devices/66001/commands").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(commands);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "bad"})
    void requiresPositiveDeviceId(String deviceId) throws Exception {
        mvc.perform(post("/api/devices/{id}/commands", deviceId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"requestId\":\"a\",\"pointId\":1,\"targetValue\":25}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(commands);
    }
}
