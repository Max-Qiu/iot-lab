package com.maxqiu.iotlab.server.controller;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.maxqiu.iotlab.server.exception.ApiExceptionHandler;
import com.maxqiu.iotlab.server.service.AlarmService;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AlarmControllerTest {
    private final AlarmService alarms = mock(AlarmService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new AlarmController(alarms))
            .setControllerAdvice(new ApiExceptionHandler()).build();

    @ParameterizedTest
    @ValueSource(strings = {"status=ACKNOWLEDGED", "deviceId=-1", "pointId=0", "acknowledged=nope", "page=0", "size=0",
            "size=101", "page=bad"})
    void rejectsInvalidFilters(String query) throws Exception {
        mvc.perform(get("/api/alarms?" + query)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
        verifyNoInteractions(alarms);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{}", "{\"acknowledgedBy\":\"  \"}", "{\"acknowledgedBy\":\"张\\n三\"}"})
    void rejectsInvalidActor(String json) throws Exception {
        mvc.perform(post("/api/alarms/1/acknowledge").contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(alarms);
    }

    @Test
    void rejectsInvalidIdAndOverlongName() throws Exception {
        mvc.perform(post("/api/alarms/0/acknowledge").contentType(MediaType.APPLICATION_JSON)
                .content("{\"acknowledgedBy\":\"小李\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/alarms/1/acknowledge").contentType(MediaType.APPLICATION_JSON)
                .content("{\"acknowledgedBy\":\"" + "王".repeat(101) + "\"}")).andExpect(status().isBadRequest());
        verifyNoInteractions(alarms);
    }
}
