package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mockito.invocation.InvocationOnMock;

import com.maxqiu.iotlab.protocol.ProtocolException;
import com.maxqiu.iotlab.server.dto.CollectTaskRequest;
import com.maxqiu.iotlab.server.dto.DeviceRequest;
import com.maxqiu.iotlab.server.dto.PointRequest;
import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.entity.IotPoint;
import com.maxqiu.iotlab.server.properties.CollectionProperties;
import com.maxqiu.iotlab.server.telemetry.PointHistoryStore;
import com.maxqiu.iotlab.server.telemetry.RedisLatestValueStore;
import com.maxqiu.iotlab.server.vo.ReadingVO;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doAnswer;

/** 十分钟实时时钟验收。只允许本次创建的任务进入调度器，其他数据库配置保持原样。 */
@SpringBootTest(properties = {"iot.collection.enabled=false", "logging.file.name=target/week03-run.log",
        "logging.level.com.maxqiu.iotlab.server.service.CollectionScheduler=DEBUG",
        "logging.level.com.maxqiu.iotlab.server.service.DeviceSessionManager=DEBUG",
        "logging.level.com.maxqiu.iotlab.server.telemetry=DEBUG"})
@EnabledIfSystemProperty(named = "week03.run", matches = "true")
@MockitoSpyBean(types = IotCollectTaskService.class)
@MockitoBean(types = {PointHistoryStore.class, RedisLatestValueStore.class})
@DirtiesContext
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@RequiredArgsConstructor
@Slf4j
class Week03RunIT {
    private final CollectionProperties properties;
    private final CollectionScheduler scheduler;
    private final IotDeviceService devices;
    private final IotCollectTaskService tasks;
    private final IotPointService points;
    private final ConfigurationDeletionService deletion;
    private final MeterReadService reader;
    private final List<Long> deviceIds = new ArrayList<>();
    private final List<Long> taskIds = new ArrayList<>();
    private final List<Long> pointIds = new ArrayList<>();
    private final List<TestMeter> meters = new ArrayList<>();
    private long origin;

    @Test
    void runFiveMeters() throws Exception {
        String prefix = "W3_" + UUID.randomUUID();
        event("BEGIN");
        try {
            for (int i = 1; i <= 5; i++) {
                TestMeter meter = new TestMeter();
                int port = meter.start();
                meters.add(meter);
                DeviceRequest request = new DeviceRequest(prefix + "_" + i, "验收电表" + i, "METER",
                        "127.0.0.1", port, 1, (byte) 1);
                IotDevice device = devices.saveDevice(null, request);
                deviceIds.add(device.getId());
                long taskId = createTask(device.getId(), 1000);
                for (int address = 0; address < 2; address++) {
                    IotPoint point = points.createPoint(device.getId(), point(taskId, address));
                    pointIds.add(point.getId());
                }
                log.info("验收设备,{},{},{},{}", i, device.getId(), taskId, port);
            }
            long currentTask = createTask(deviceIds.getFirst(), 5000);
            log.info("电流任务,{}", currentTask);
            // 保留原 SQL、事务事件、定期核对和调度器，过滤掉开发库里与验收无关的任务。
            doAnswer((InvocationOnMock call) -> {
                List<?> active = (List<?>) call.callRealMethod();
                return active.stream().map(IotCollectTask.class::cast)
                        .filter((IotCollectTask task) -> taskIds.contains(task.getId())).toList();
            }).when(tasks).listSchedulable();
            properties.setEnabled(true);
            scheduler.start();
            // 首次连接和类加载预热，不计入连续 600 秒的统计窗口。
            Thread.sleep(5500);
            origin = System.nanoTime();
            event("START");
            at(60);
            points.updatePoint(pointIds.get(1), point(currentTask, 1));
            event("SPLIT");
            at(180);
            tasks.updateTask(currentTask, task(deviceIds.getFirst(), 2000));
            event("CHANGE");
            at(300);
            TestMeter last = meters.getLast();
            last.interruptNextRead();
            event("OFFLINE");
            event("MANUAL_BEGIN");
            ProtocolException failure = assertThrows(ProtocolException.class, () -> reader.execute(taskIds.get(4)));
            event("MANUAL_" + failure.getKind());
            at(390);
            last.start();
            event("ONLINE");
            at(450);
            event("PROBE_BEGIN");
            List<ReadingVO> readings = reader.execute(taskIds.get(4));
            assertEquals(2, readings.size());
            assertEquals("08 9D", readings.getFirst().rawHex());
            assertEquals("02 0B", readings.getLast().rawHex());
            event("PROBE_OK");
            at(600);
            event("END");
        } finally {
            scheduler.stop();
            try {
                for (long id : pointIds) {
                    points.deletePoint(id);
                }
                for (long id : taskIds) {
                    deletion.deleteTask(id);
                }
                for (long id : deviceIds) {
                    deletion.deleteDevice(id);
                }
            } finally {
                for (TestMeter meter : meters) {
                    meter.close();
                }
            }
            event("CLEAN");
        }
    }

    private static void event(String name) {
        log.info("验收事件,{},{}", name, System.currentTimeMillis());
    }

    private void at(int seconds) throws InterruptedException {
        long remaining = TimeUnit.SECONDS.toNanos(seconds) - (System.nanoTime() - origin);
        TimeUnit.NANOSECONDS.sleep(remaining);
    }

    private long createTask(long deviceId, int intervalMs) {
        IotCollectTask created = tasks.createTask(task(deviceId, intervalMs));
        taskIds.add(created.getId());
        return created.getId();
    }

    private static CollectTaskRequest task(long deviceId, int intervalMs) {
        return new CollectTaskRequest(deviceId, intervalMs == 1000 ? "常规任务" : "电流任务",
                intervalMs, 2000, 1, (byte) 1);
    }

    private static PointRequest point(long taskId, int address) {
        boolean voltage = address == 0;
        return new PointRequest(voltage ? "VOLTAGE" : "CURRENT", voltage ? "电压" : "电流",
                taskId, 3, address, "UINT16", "ABCD", new BigDecimal(voltage ? "0.1" : "0.01"),
                BigDecimal.ZERO, voltage ? "V" : "A", (byte) 1, (byte) 0);
    }
}
