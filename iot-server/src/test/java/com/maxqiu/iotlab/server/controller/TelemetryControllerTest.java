package com.maxqiu.iotlab.server.controller;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.maxqiu.iotlab.server.exception.ApiExceptionHandler;
import com.maxqiu.iotlab.server.service.TelemetryQueryService;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TelemetryControllerTest {
    private static final String HISTORY = "/api/points/101/history";
    private static final String RANGE = "?from=2026-12-22T08:00:00Z&to=2026-12-22T09:00:00Z";
    private final TelemetryQueryService queries = mock(TelemetryQueryService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new TelemetryController(queries))
            .setControllerAdvice(new ApiExceptionHandler()).build();

    @ParameterizedTest
    @ValueSource(strings = {"/api/devices/0/latest", "/api/devices/abc/latest", "/api/points/-1/history" + RANGE,
            HISTORY, HISTORY + "?from=2026-12-22T08:00:00Z", HISTORY + "?from=bad&to=2026-12-22T09:00:00Z",
            HISTORY + "?from=2026-12-22T08:00:00&to=2026-12-22T09:00:00Z",
            HISTORY + RANGE + "&page=0", HISTORY + RANGE + "&size=0", HISTORY + RANGE + "&size=1001",
            HISTORY + RANGE + "&page=abc"})
    void rejectsInvalidParametersBeforeQuery(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").isNotEmpty());
        verifyNoInteractions(queries);
    }
}
