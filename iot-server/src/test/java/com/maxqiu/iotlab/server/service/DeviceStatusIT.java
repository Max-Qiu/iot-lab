package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import org.junit.jupiter.api.Test;

import com.maxqiu.iotlab.protocol.ProtocolException;
import com.maxqiu.iotlab.server.dto.CollectTaskRequest;
import com.maxqiu.iotlab.server.dto.DeviceRequest;
import com.maxqiu.iotlab.server.dto.PointRequest;
import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.entity.IotPoint;

import lombok.RequiredArgsConstructor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 在回滚事务中直接触发自动采集的单次尝试，不投递历史或 Redis，不调度已有设备。 */
@SpringBootTest(properties = "iot.collection.enabled=false")
@Transactional
@DirtiesContext
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@RequiredArgsConstructor
class DeviceStatusIT {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS");
    private final WebApplicationContext context;
    private final IotDeviceService devices;
    private final IotCollectTaskService tasks;
    private final IotPointService points;
    private final MeterReadService reader;

    @Test
    void reportsTimeoutOncePerAttemptAndRecoversOnTheSameMeter() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).build();
        try (TestMeter meter = new TestMeter()) {
            DeviceRequest request = new DeviceRequest("W5_" + UUID.randomUUID(), "状态电表",
                    "METER", "127.0.0.1", meter.start(), 1, (byte) 1);
            IotDevice device = devices.saveDevice(null, request);
            long id = device.getId();
            String path = "/api/devices/" + id;
            IotCollectTask task = tasks.createTask(new CollectTaskRequest(id, "电表采集", 1000, 300, 0, (byte) 1));
            IotPoint voltage = points.createPoint(id, new PointRequest("VOLTAGE", "电压", task.getId(),
                    3, 0, "UINT16", "ABCD", new BigDecimal("0.1"), BigDecimal.ZERO, "V", (byte) 1, (byte) 0));
            points.createPoint(id, new PointRequest("CURRENT", "电流", task.getId(),
                    3, 1, "UINT16", "ABCD", new BigDecimal("0.01"), BigDecimal.ZERO, "A", (byte) 1, (byte) 0));
            reader.testConnection(id);
            assertThat(devices.requireDevice(id).getStatus()).isEqualTo("UNKNOWN");
            CollectionAttempt good = reader.collect(task.getId());
            assertThat(good.failure()).isNull();
            LocalDateTime sampled = LocalDateTime.ofInstant(good.samples().getFirst().collectedAt(), ZoneOffset.UTC);
            mvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("ONLINE"))
                    .andExpect(jsonPath("$.lastSeenAt").value(TIME.format(sampled)))
                    .andExpect(jsonPath("$.lastSuccessAt").value(TIME.format(sampled)))
                    .andExpect(jsonPath("$.consecutiveFailureCount").value(0))
                    .andExpect(jsonPath("$.connectionVersion").doesNotExist());

            meter.dropNextRead();
            CollectionAttempt timeout = reader.collect(task.getId());
            assertThat(timeout.failure().getKind()).isEqualTo(ProtocolException.Kind.TIMEOUT);
            assertThat(timeout.samples()).hasSize(2);
            mvc.perform(get(path))
                    .andExpect(jsonPath("$.status").value("OFFLINE"))
                    .andExpect(jsonPath("$.lastSeenAt").value(TIME.format(sampled)))
                    .andExpect(jsonPath("$.lastSuccessAt").value(TIME.format(sampled)))
                    .andExpect(jsonPath("$.consecutiveFailureCount").value(1))
                    .andExpect(jsonPath("$.lastError").value(containsString("TIMEOUT")));
            reader.collect(task.getId());
            assertThat(devices.requireDevice(id).getConsecutiveFailureCount()).isEqualTo(2L);

            meter.start();
            reader.readPoint(voltage.getId());
            IotDevice recovered = devices.requireDevice(id);
            assertThat(recovered.getStatus()).isEqualTo("ONLINE");
            assertThat(recovered.getLastSuccessAt()).isAfter(sampled);
            assertThat(recovered.getLastError()).isNull();
            assertThat(recovered.getConsecutiveFailureCount()).isZero();
            reader.execute(task.getId());
            mvc.perform(get("/api/devices"))
                    .andExpect(jsonPath("$[?(@.id == " + id + ")].status").value(hasItem("ONLINE")));
        }
    }

    @Test
    void preservesGoodTimeAcrossPartialFailuresAndRejectsObsoleteConnections() {
        String code = "W5_" + UUID.randomUUID();
        DeviceRequest original = new DeviceRequest(code, "电表", "METER", "127.0.0.1", 1502, 1, (byte) 1);
        IotDevice device = devices.saveDevice(null, original);
        long id = device.getId();
        Instant first = Instant.parse("2026-01-02T03:04:05.123Z");
        DeviceReadState partial = new DeviceReadState();
        partial.received(first);
        partial.decoded();
        partial.failed(new ProtocolException(ProtocolException.Kind.TIMEOUT, "超时", null), first.plusMillis(50));
        devices.recordRead(device, partial);
        IotDevice offline = devices.requireDevice(id);
        assertThat(offline.getStatus()).isEqualTo("OFFLINE");
        assertThat(offline.getConsecutiveFailureCount()).isOne();

        DeviceReadState exceptionFrame = new DeviceReadState();
        exceptionFrame.failed(new ProtocolException(ProtocolException.Kind.DEVICE_RESPONSE, "非法地址", null),
                first.plusMillis(100));
        devices.recordRead(device, exceptionFrame);
        IotDevice renamed = devices.saveDevice(id,
                new DeviceRequest(code, "改名", "METER", "127.0.0.1", 1502, 1, (byte) 1));
        assertThat(renamed.getStatus()).isEqualTo("ONLINE");
        assertThat(renamed.getLastSeenAt()).isEqualTo("2026-01-02T03:04:05.223");
        assertThat(renamed.getLastSuccessAt()).isEqualTo("2026-01-02T03:04:05.123");
        assertThat(renamed.getLastError()).isNull();
        assertThat(renamed.getConsecutiveFailureCount()).isZero();

        IotDevice disabled = devices.saveDevice(id,
                new DeviceRequest(code, "电表", "METER", "127.0.0.1", 1502, 1, (byte) 0));
        assertThat(disabled.getStatus()).isEqualTo("UNKNOWN");
        assertThat(disabled.getLastSuccessAt()).isEqualTo(renamed.getLastSuccessAt());
        IotDevice enabled = devices.saveDevice(id, original);
        devices.recordRead(device, partial);
        assertThat(devices.requireDevice(id).getStatus()).isEqualTo("UNKNOWN");
        devices.recordRead(enabled, partial);
        IotDevice changed = devices.saveDevice(id,
                new DeviceRequest(code, "电表", "METER", "127.0.0.1", 1502, 2, (byte) 1));
        assertThat(changed.getStatus()).isEqualTo("UNKNOWN");
        assertThat(changed.getLastSeenAt()).isNull();
        assertThat(changed.getLastSuccessAt()).isNull();
        assertThat(changed.getConsecutiveFailureCount()).isZero();
        assertThat(changed.getLastError()).isNull();
    }
}
