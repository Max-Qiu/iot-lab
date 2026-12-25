package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.invocation.InvocationOnMock;

import com.maxqiu.iotlab.protocol.ProtocolException;
import com.maxqiu.iotlab.protocol.ProtocolException.Kind;
import com.maxqiu.iotlab.server.entity.IotDeviceCommand;
import com.maxqiu.iotlab.server.entity.IotDeviceCommand.Status;
import com.maxqiu.iotlab.server.properties.ControlProperties;

import lombok.RequiredArgsConstructor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 真实 MVC、MySQL 唯一索引和独立事务。替换白名单数据检查和设备连接，测试不向端口发包。 */
@SpringBootTest(properties = {"iot.collection.enabled=false", "iot.control.username=operator",
        "iot.control.token=test-command-token", "iot.control.writable=true"})
@MockitoBean(types = {SimulatorWritePolicy.class, TemperatureSetpointWriter.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@RequiredArgsConstructor
class DeviceCommandApiIT {
    private static final String AUTH = "Bearer test-command-token";
    private static final BigDecimal TARGET = new BigDecimal("35.5");

    private final WebApplicationContext context;
    private final ControlProperties control;
    private final IotDeviceCommandService audit;
    private final SimulatorWritePolicy policy;
    private final TemperatureSetpointWriter writer;
    private final String requestId = UUID.randomUUID().toString();
    private MockMvc mvc;

    @BeforeEach
    void prepare() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        when(policy.validateAndGetTimeoutMs(any())).thenReturn(1000);
    }

    @AfterEach
    void cleanUp() {
        control.setUsername("operator");
        control.setWritable(true);
        LambdaQueryWrapper<IotDeviceCommand> query = new LambdaQueryWrapper<>();
        query.eq(IotDeviceCommand::getRequestId, requestId);
        audit.remove(query);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"Basic test-command-token", "Bearer wrong"})
    void refusesUnauthenticatedRequestsWithoutTrustingBody(String authorization) throws Exception {
        submit(authorization, "35.5").andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
        IotDeviceCommand command = stored(Status.REJECTED);
        assertThat(command.getRequestedBy()).isNull();
        assertThat(command.getResponse()).doesNotContain("token", "wrong");
        submit(AUTH, "35.5").andExpect(status().isConflict());
        verifyNoInteractions(policy, writer);
    }

    @Test
    void authenticatedOperatorStillNeedsWriteAccess() throws Exception {
        control.setWritable(false);
        submit(AUTH, "35.5").andExpect(status().isForbidden());
        assertThat(stored(Status.REJECTED).getRequestedBy()).isEqualTo("operator");
        verifyNoInteractions(policy, writer);
    }

    @Test
    void refusedCommandIsFinalEvenAfterPolicyChanges() throws Exception {
        when(policy.validateAndGetTimeoutMs(any())).thenThrow(new IllegalArgumentException("点位不可写"))
                .thenReturn(1000);
        for (int attempt = 0; attempt < 2; attempt++) {
            submit(AUTH, "35.5").andExpect(status().is(422)).andExpect(jsonPath("$.status").value("REJECTED"));
        }
        assertThat(stored(Status.REJECTED).getResponse()).isEqualTo("点位不可写");
        verify(policy).validateAndGetTimeoutMs(any());
        verifyNoInteractions(writer);
    }

    @Test
    void concurrentRetrySeesCommittedPendingThenOriginalReceipt() throws Exception {
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(writer.writeAndVerify(TARGET, 1000)).thenAnswer((InvocationOnMock invocation) -> {
            writing.countDown();
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            return TARGET;
        });
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<ResultActions> first = executor.submit(() -> submit(AUTH, "35.5"));
            try {
                assertThat(writing.await(5, TimeUnit.SECONDS)).isTrue();
                submit(AUTH, "35.50").andExpect(status().isAccepted())
                        .andExpect(jsonPath("$.status").value("PENDING"))
                        .andExpect(jsonPath("$.completedAt").value(nullValue()));
                submit(AUTH, "35.6").andExpect(status().isConflict());
            } finally {
                release.countDown();
            }
            first.get(5, TimeUnit.SECONDS).andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("SUCCESS"))
                    .andExpect(jsonPath("$.requestedBy").value("operator"))
                    .andExpect(jsonPath("$.completedAt", matchesPattern(".*\\.\\d{3}Z")));
        }
        IotDeviceCommand command = stored(Status.SUCCESS);
        assertThat(command.getResponse()).contains("FC06", "FC03", "35.5");
        submit(AUTH, "35.500").andExpect(status().isOk()).andExpect(jsonPath("$.response").value(command.getResponse()));
        submit(null, "35.5").andExpect(status().isUnauthorized()).andExpect(jsonPath("$.requestedBy").doesNotExist());
        control.setWritable(false);
        submit(AUTH, "35.5").andExpect(status().isForbidden());
        control.setWritable(true);
        control.setUsername("another");
        submit(AUTH, "35.5").andExpect(status().isConflict());
        assertThatIllegalStateException().isThrownBy(() -> audit.complete(command, Status.UNKNOWN, "迟到结果"));
        assertThat(stored(Status.SUCCESS).getCompletedAt()).isEqualTo(command.getCompletedAt());
        verify(writer).writeAndVerify(TARGET, 1000);
    }

    @ParameterizedTest
    @CsvSource({"TIMEOUT, UNKNOWN", "INVALID_RESPONSE, UNKNOWN", "COMMUNICATION, UNKNOWN",
            "CONNECTION, FAILED", "DEVICE_RESPONSE, FAILED"})
    void neverResendsAfterProtocolFailure(Kind kind, Status expected) throws Exception {
        when(writer.writeAndVerify(TARGET, 1000)).thenThrow(new ProtocolException(kind, "模拟协议异常", null));
        for (int attempt = 0; attempt < 2; attempt++) {
            submit(AUTH, "35.5").andExpect(status().isBadGateway())
                    .andExpect(jsonPath("$.status").value(expected.name()));
        }
        assertThat(stored(expected).getResponse()).isEqualTo("模拟协议异常");
        verify(writer).writeAndVerify(TARGET, 1000);
    }

    private ResultActions submit(String authorization, String value) throws Exception {
        String body = """
                {"requestId":"%s","pointId":660012,"targetValue":%s,"requestedBy":"fake"}
                """.formatted(requestId, value);
        MockHttpServletRequestBuilder builder = post("/api/devices/66001/commands");
        builder.contentType(MediaType.APPLICATION_JSON);
        builder.content(body);
        if (authorization != null) {
            builder.header(HttpHeaders.AUTHORIZATION, authorization);
        }
        return mvc.perform(builder);
    }

    private IotDeviceCommand stored(Status expected) {
        IotDeviceCommand command = audit.getByRequestId(requestId);
        assertThat(command.getStatus()).isEqualTo(expected);
        assertThat(command.getDeviceId()).isEqualTo(66001L);
        assertThat(command.getPointId()).isEqualTo(660012L);
        assertThat(command.getTargetValue()).isEqualByComparingTo(TARGET);
        assertThat(command.getCompletedAt()).isAfterOrEqualTo(command.getRequestedAt());
        return command;
    }
}
