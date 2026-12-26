package com.maxqiu.iotlab.server.service;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;

import com.maxqiu.iotlab.server.dto.CollectTaskRequest;
import com.maxqiu.iotlab.server.dto.DeviceRequest;
import com.maxqiu.iotlab.server.dto.PointRequest;
import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.entity.IotPoint;

import lombok.RequiredArgsConstructor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 用真实 MySQL、定时器和工作池验证变更。替换设备读取，避免自动访问开发库中其他设备。 */
@SpringBootTest(properties = {"iot.collection.enabled=true", "iot.collection.refresh-interval-ms=60000"})
@MockitoBean(types = MeterReadService.class)
@DirtiesContext
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@RequiredArgsConstructor
class CollectionSchedulerIT {
    private final IotDeviceService devices;
    private final IotCollectTaskService tasks;
    private final IotPointService points;
    private final ConfigurationDeletionService deletion;
    private final TransactionTemplate transactions;
    private final MeterReadService reader;
    private final BlockingQueue<String> runs = new LinkedBlockingQueue<>();

    @Test
    void loadsSeedOnStartupAndAppliesOnlyCommittedChanges() throws Exception {
        when(reader.collect(anyLong())).thenReturn(new CollectionAttempt(List.of(), null));
        verify(reader, timeout(5000).atLeastOnce()).collect(10L);
        IotCollectTask seed = tasks.listSchedulable().stream().filter((IotCollectTask task) -> task.getId() == 10L)
                .findFirst().orElseThrow();
        assertEquals(1, seed.getRetryCount(), "调度查询必须加载示例任务的重试次数");
        String code = "SCHED_IT_" + UUID.randomUUID();
        DeviceRequest enabled = new DeviceRequest(code, "调度测试", "METER", "127.0.0.1", 1502, 1, (byte) 1);
        DeviceRequest disabled = new DeviceRequest(code, "调度测试", "METER", "127.0.0.1", 1502, 1, (byte) 0);
        IotDevice device = devices.saveDevice(null, enabled);
        long deviceId = device.getId();
        CollectTaskRequest fast = new CollectTaskRequest(deviceId, "快速采集", 200, 500, 0, (byte) 1);
        CollectTaskRequest slow = new CollectTaskRequest(deviceId, "慢速采集", 10000, 500, 0, (byte) 1);
        CollectTaskRequest paused = new CollectTaskRequest(deviceId, "暂停采集", 200, 500, 0, (byte) 0);
        try {
            IotCollectTask task = tasks.createTask(fast);
            long taskId = task.getId();
            try {
                when(reader.collect(taskId)).thenAnswer((InvocationOnMock call) -> {
                    runs.add(Thread.currentThread().getName());
                    return new CollectionAttempt(List.of(), null);
                });
                assertNull(runs.poll(500, TimeUnit.MILLISECONDS), "空任务不应调度");
                PointRequest pointRequest = new PointRequest("SWITCH", "开关", taskId, 1, 0, "BOOL", null, null, null,
                        null, (byte) 1, (byte) 0);
                IotPoint point = points.createPoint(deviceId, pointRequest);
                try {
                    expectRuns();
                    transactions.executeWithoutResult((TransactionStatus transaction) -> {
                        tasks.updateTask(taskId, paused);
                        transaction.setRollbackOnly();
                    });
                    expectRuns();
                    tasks.updateTask(taskId, slow);
                    expectStopped();
                    tasks.updateTask(taskId, fast);
                    expectRuns();
                    tasks.updateTask(taskId, paused);
                    expectStopped();
                    tasks.updateTask(taskId, fast);
                    expectRuns();
                    devices.saveDevice(deviceId, disabled);
                    expectStopped();
                    devices.saveDevice(deviceId, enabled);
                    expectRuns();
                } finally {
                    points.deletePoint(point.getId());
                }
                expectStopped();
            } finally {
                deletion.deleteTask(taskId);
            }
            expectStopped();
        } finally {
            deletion.deleteDevice(deviceId);
        }
    }

    private void expectRuns() throws InterruptedException {
        runs.clear();
        for (int i = 0; i < 2; i++) {
            String threadName = runs.poll(3, TimeUnit.SECONDS);
            assertNotNull(threadName, "应在定期核对之前响应事务提交并触发采集");
            assertTrue(threadName.startsWith("iot-collector-"));
        }
    }

    private void expectStopped() throws InterruptedException {
        // 允许提交前已开始的一轮完成。若旧的 200 ms 周期仍在运行，无法出现连续 600 ms 的空窗。
        runs.clear();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (runs.poll(600, TimeUnit.MILLISECONDS) != null) {
            assertTrue(System.nanoTime() < deadline, "旧周期未取消");
        }
    }
}
