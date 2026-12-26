package com.maxqiu.iotlab.server;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import com.maxqiu.iotlab.server.entity.IotDeviceCommand;
import com.maxqiu.iotlab.server.service.IotDeviceCommandService;

import lombok.RequiredArgsConstructor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 仅在第 6 周独立演示库和专用模拟器上执行。保留命令审计，设定值保持在初始的 25.0 ℃。 */
@SpringBootTest(properties = {"iot.collection.enabled=false", "iot.control.username=simulator-it",
        "iot.control.token=local-mvc-only", "iot.control.writable=true"})
@EnabledIfEnvironmentVariable(named = "SPRING_DATASOURCE_URL", matches = "jdbc:mysql://[^/]+/iot_lab_week06(\\?.*)?")
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@RequiredArgsConstructor
class DeviceCommandSimulatorIT {
    private final WebApplicationContext context;
    private final IotDeviceCommandService audit;

    @Test
    void sendsOneWriteForConcurrentIdenticalRequests() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();
        String requestId = UUID.randomUUID().toString();
        submit(mvc, UUID.randomUUID().toString(), 660011, "25.0").andExpect(status().is(422));
        submit(mvc, UUID.randomUUID().toString(), 660012, "90.1").andExpect(status().is(422));
        submit(mvc, UUID.randomUUID().toString(), 660012, "25.01").andExpect(status().is(422));

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Integer>> requests = new ArrayList<>();
            for (int index = 0; index < 12; index++) {
                requests.add(executor
                        .submit(() -> submit(mvc, requestId, 660012, "25.0").andReturn().getResponse().getStatus()));
            }
            for (Future<Integer> request : requests) {
                assertThat(request.get(10, TimeUnit.SECONDS)).isIn(200, 202);
            }
        }
        submit(mvc, requestId, 660012, "25").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCESS"));
        submit(mvc, requestId, 660012, "26").andExpect(status().isConflict());
        submit(mvc, requestId, 660011, "25").andExpect(status().isConflict());
        IotDeviceCommand command = audit.getByRequestId(requestId);
        assertThat(command.getRequestedBy()).isEqualTo("simulator-it");
        assertThat(command.getTargetValue()).isEqualByComparingTo("25");
        assertThat(command.getResponse()).contains("FC06", "FC03", "25.0");
        assertThat(command.getCompletedAt()).isAfterOrEqualTo(command.getRequestedAt());
    }

    private ResultActions submit(MockMvc mvc, String requestId, long pointId, String target) throws Exception {
        String body = """
                {"requestId":"%s","pointId":%d,"targetValue":%s}
                """.formatted(requestId, pointId, target);
        return mvc.perform(post("/api/devices/66001/commands").contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, "Bearer local-mvc-only").content(body));
    }
}
