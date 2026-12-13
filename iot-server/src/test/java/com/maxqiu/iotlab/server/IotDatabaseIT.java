package com.maxqiu.iotlab.server;

import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.entity.IotPoint;
import com.maxqiu.iotlab.server.service.IotCollectTaskService;
import com.maxqiu.iotlab.server.service.IotDeviceService;
import com.maxqiu.iotlab.server.service.IotPointService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 通过实际的 Service 和 Mapper 读取 MySQL，核对 sql/week02.sql 中的模拟电表配置。
 *
 * <p>先手动导入示例数据，再在 IDEA 中运行本类。测试使用只读连接，无需启动 Web 服务或模拟器。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.datasource.hikari.read-only=true",
        "spring.sql.init.mode=never"
})
class IotDatabaseIT {
    private static final String DEVICE_CODE = "METER_01";
    private static final long TASK_ID = 10L;

    @Autowired
    private IotDeviceService deviceService;

    @Autowired
    private IotCollectTaskService taskService;

    @Autowired
    private IotPointService pointService;

    @Test
    @DisplayName("按设备编码查询模拟电表，核对 Modbus TCP 连接参数")
    void readsMeterConnectionSettings() {
        IotDevice meter = findMeter();

        assertThat(meter.getDeviceName()).isEqualTo("1 号电表");
        assertThat(meter.getDeviceType()).isEqualTo("METER");
        assertThat(meter.getHost()).isEqualTo("127.0.0.1");
        assertThat(meter.getPort()).isEqualTo(1502);
        assertThat(meter.getUnitId()).isEqualTo(1);
        assertThat(meter.getEnabled()).isEqualTo((byte) 1);
    }

    @Test
    @DisplayName("核对采集任务的设备归属、周期、超时和重试次数")
    void readsMeterCollectionTask() {
        IotDevice meter = findMeter();
        IotCollectTask task = taskService.getById(TASK_ID);

        assertThat(task).as("示例采集任务 %s", TASK_ID).isNotNull();
        assertThat(task.getDeviceId()).isEqualTo(meter.getId());
        assertThat(task.getTaskName()).isEqualTo("电表快速采集");
        assertThat(task.getIntervalMs()).isEqualTo(1000);
        assertThat(task.getTimeoutMs()).isEqualTo(2000);
        assertThat(task.getRetryCount()).isEqualTo(1);
        assertThat(task.getEnabled()).isEqualTo((byte) 1);
    }

    @Test
    @DisplayName("按设备和任务查询电压、电流点位，核对寄存器与解码配置")
    void readsMeterPointSettings() {
        IotDevice meter = findMeter();
        // 同一台设备可以有多个任务。限定两个示例点位，允许以后在同一任务中增加其他点位。
        List<IotPoint> points = pointService.lambdaQuery()
                .eq(IotPoint::getDeviceId, meter.getId())
                .eq(IotPoint::getCollectTaskId, TASK_ID)
                .in(IotPoint::getPointCode, "VOLTAGE", "CURRENT")
                .orderByAsc(IotPoint::getRegisterAddress)
                .list();

        assertThat(points).as("任务 %s 的电表点位，按零基地址排序", TASK_ID)
                .extracting(IotPoint::getPointCode)
                .containsExactly("VOLTAGE", "CURRENT");
        assertPoint(points.get(0), "电压", 0, "0.1", "V");
        assertPoint(points.get(1), "电流", 1, "0.01", "A");
    }

    private IotDevice findMeter() {
        // device_code 只有普通索引，显式检查重复编码，避免误取第一条记录。
        List<IotDevice> meters = deviceService.lambdaQuery()
                .eq(IotDevice::getDeviceCode, DEVICE_CODE)
                .list();
        assertThat(meters).as("请核对 sql/week02.sql 中的设备 %s", DEVICE_CODE).hasSize(1);
        return meters.getFirst();
    }

    private static void assertPoint(IotPoint point, String name, int address, String scaleFactor, String unit) {
        assertThat(point.getPointName()).isEqualTo(name);
        assertThat(point.getFunctionCode()).isEqualTo(3);
        assertThat(point.getRegisterAddress()).isEqualTo(address);
        assertThat(point.getDataType()).isEqualTo("UINT16");
        assertThat(point.getByteOrder()).isEqualTo("ABCD");
        // MySQL DECIMAL(24, 12) 会保留末尾的零，比较数值时应忽略小数位数的差异。
        assertThat(point.getScaleFactor()).as("%s比例", name).isEqualByComparingTo(scaleFactor);
        assertThat(point.getValueOffset()).as("%s偏移量", name).isZero();
        assertThat(point.getUnit()).isEqualTo(unit);
        assertThat(point.getEnabled()).isEqualTo((byte) 1);
        assertThat(point.getWritable()).isEqualTo((byte) 0);
    }
}
