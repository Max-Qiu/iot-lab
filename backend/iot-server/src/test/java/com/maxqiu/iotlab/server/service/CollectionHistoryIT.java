package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.maxqiu.iotlab.server.dto.CollectTaskRequest;
import com.maxqiu.iotlab.server.dto.DeviceRequest;
import com.maxqiu.iotlab.server.dto.PointRequest;
import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.entity.IotPoint;
import com.maxqiu.iotlab.server.telemetry.HistoryBatchWriter;
import com.maxqiu.iotlab.server.telemetry.PointHistoryStore;
import com.maxqiu.iotlab.server.telemetry.PointSample;
import com.maxqiu.iotlab.server.telemetry.RedisLatestValueStore;

import lombok.RequiredArgsConstructor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 使用本机临时端口和真实 MySQL，仅调度本次创建的任务。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {"iot.collection.enabled=false",
        "iot.history.batch-size=2", "iot.history.max-wait-ms=30000"})
@MockitoBean(types = RedisLatestValueStore.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@RequiredArgsConstructor
@DirtiesContext
class CollectionHistoryIT {
    private final CollectionScheduler scheduler;
    private final ThreadPoolTaskExecutor workers;
    private final IotDeviceService devices;
    private final IotCollectTaskService tasks;
    private final IotPointService points;
    private final PointHistoryStore history;
    private final HistoryBatchWriter writer;
    private final ConfigurationDeletionService deletion;
    private final JdbcTemplate jdbc;
    private IotDevice device;
    private IotCollectTask task;
    private IotPoint point;

    @Test
    void persistsTwoScheduledReads() throws Exception {
        try (TestMeter meter = new TestMeter()) {
            DeviceRequest deviceRequest = new DeviceRequest("W4_" + UUID.randomUUID(), "历史测试电表", "METER", "127.0.0.1",
                    meter.start(), 1, (byte) 1);
            device = devices.saveDevice(null, deviceRequest);
            task = tasks.createTask(new CollectTaskRequest(device.getId(), "历史测试任务", 200, 2000, 0, (byte) 1));
            PointRequest request = new PointRequest("VOLTAGE", "电压", task.getId(), 3, 0, "UINT16", "ABCD",
                    new BigDecimal("0.1"), BigDecimal.ZERO, "V", (byte) 1, (byte) 0);
            point = points.createPoint(device.getId(), request);
            scheduler.reconcile(List.of(task));
            // 等待上限短于凑批超时，必须由两轮采集达到条数阈值后异步提交。
            List<PointSample> samples = await().atMost(8, TimeUnit.SECONDS)
                    .until(() -> history.findByPoint(point.getId(), LocalDateTime.of(1970, 1, 1, 0, 0),
                            LocalDateTime.now().truncatedTo(ChronoUnit.MILLIS).plus(1, ChronoUnit.MILLIS), 0, 2),
                            (List<PointSample> result) -> result.size() == 2);
            assertThat(samples).extracting(PointSample::sampleId).doesNotHaveDuplicates();
            for (PointSample sample : samples) {
                assertThat(sample.quality()).isEqualTo(PointSample.Quality.GOOD);
                assertThat(sample.raw()).isEqualTo("08 9D");
                assertThat(sample.value()).isEqualTo(new BigDecimal("220.5"));
            }
        }
    }

    @AfterEach
    void cleanUp() {
        // 跨线程写入无法依赖测试事务回滚。先停止生产并排空，清理范围限定到本次新建的设备和点位。
        scheduler.stop();
        workers.shutdown();
        writer.stop();
        if (point != null) {
            jdbc.update("DELETE FROM iot_point_history WHERE device_id = ? AND point_id = ?", device.getId(),
                    point.getId());
            points.deletePoint(point.getId());
        }
        if (task != null) {
            deletion.deleteTask(task.getId());
        }
        if (device != null) {
            deletion.deleteDevice(device.getId());
        }
    }
}
