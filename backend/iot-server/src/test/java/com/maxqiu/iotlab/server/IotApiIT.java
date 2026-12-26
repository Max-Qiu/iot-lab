package com.maxqiu.iotlab.server;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.UUID;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import com.maxqiu.iotlab.server.vo.IotCollectTaskVO;
import com.maxqiu.iotlab.server.vo.IotDeviceVO;
import com.maxqiu.iotlab.server.vo.IotPointVO;

import lombok.RequiredArgsConstructor;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 通过 Spring MVC、MyBatis-Plus 和 MySQL 验证增删改查。使用独立测试数据，每个用例结束后回滚。
 * MySQL 的自增序号仍可能前移。执行前请确认是开发库，运行模拟器并导入 sql/data.sql。
 */
@SpringBootTest(properties = "iot.collection.enabled=false")
// 示例设备会保留长连接，避免其他测试上下文关闭共享驱动后继续复用旧客户端。
@DirtiesContext
@Transactional
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@RequiredArgsConstructor
class IotApiIT {
    private static final String DEVICES = "/api/devices";
    private static final String TASKS = "/api/collect-tasks";
    private static final String POINTS = "/api/points";

    private final WebApplicationContext context;
    private final ObjectMapper json;
    private final JdbcTemplate jdbc;
    private MockMvc mvc;

    @BeforeEach
    void configureMvc() {
        // 固定读数来自单表模拟器，开发库可能配置了动态变化的多表模拟器。测试结束后回滚。
        jdbc.update("UPDATE iot_device SET port = 1502 WHERE id = 1");
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void readsSeededMeter() throws Exception {
        mvc.perform(post(DEVICES + "/1/test-connection"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.connected").value(true));
        mvc.perform(post(TASKS + "/10/execute")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].rawHex").value("08 9D")).andExpect(jsonPath("$[0].value").value(220.5))
                .andExpect(jsonPath("$[1].rawHex").value("02 0B")).andExpect(jsonPath("$[1].value").value(5.23));
    }

    @Test
    void updatesTaskFrequencyAndRejectsInvalidDeviceOrInterval() throws Exception {
        IotDeviceVO device = create(DEVICES, deviceBody(), IotDeviceVO.class);
        String original = taskBody(device.id(), 2000);
        IotCollectTaskVO task = create(TASKS, original, IotCollectTaskVO.class);
        String path = TASKS + "/" + task.id();
        String updated = """
                {"deviceId":%d,"taskName":"电表快速采集","intervalMs":200,"timeoutMs":500,"retryCount":1,"enabled":0}
                """.formatted(device.id());
        mvc.perform(put(path).contentType(APPLICATION_JSON).content(updated))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(task.id()))
                .andExpect(jsonPath("$.intervalMs").value(200)).andExpect(jsonPath("$.timeoutMs").value(500))
                .andExpect(jsonPath("$.retryCount").value(1)).andExpect(jsonPath("$.enabled").value(0));
        mvc.perform(put(path).contentType(APPLICATION_JSON).content(updated.replace("\"intervalMs\":200", "\"intervalMs\":0")))
                .andExpect(status().isBadRequest());
        mvc.perform(put(path).contentType(APPLICATION_JSON).content(taskBody(1L, 500)))
                .andExpect(status().isBadRequest());
        mvc.perform(put(path).contentType(APPLICATION_JSON).content(original))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(1));
        mvc.perform(delete(path)).andExpect(status().isNoContent());
        mvc.perform(put(path).contentType(APPLICATION_JSON).content(original)).andExpect(status().isNotFound());
    }

    @Test
    void rejectsNonPositiveResourceIds() throws Exception {
        mvc.perform(get(DEVICES + "/0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").isNotEmpty());
        mvc.perform(post(TASKS + "/-1/execute")).andExpect(status().isBadRequest());
        mvc.perform(get(DEVICES + "/-1/points")).andExpect(status().isBadRequest());
        mvc.perform(put(POINTS + "/0").contentType(APPLICATION_JSON).content(pointBody(null, 0, "1")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void reportsBodyFieldErrorsWithValidPathId() throws Exception {
        mvc.perform(put(DEVICES + "/1").contentType(APPLICATION_JSON).content(deviceBody(65536)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("port")));
    }

    @Test
    void preservesCommunicationStateWhenEditingDevice() throws Exception {
        String body = deviceBody();
        IotDeviceVO device = create(DEVICES, body, IotDeviceVO.class);
        // 模拟采集流程已经记录有效响应，修改设备名称时必须保留通信状态和毫秒精度。
        String lastSeenAt = "2026-01-02 03:04:05.123";
        jdbc.update("UPDATE iot_device SET status = 'ONLINE', last_seen_at = ? WHERE id = ?",
                lastSeenAt, device.id());
        String path = DEVICES + "/" + device.id();
        mvc.perform(put(path).contentType(APPLICATION_JSON).content(body.replace("测试电表", "新名称")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deviceName").value("新名称"))
                .andExpect(jsonPath("$.status").value("ONLINE"))
                .andExpect(jsonPath("$.lastSeenAt").value(lastSeenAt));
        mvc.perform(get(path)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ONLINE"))
                .andExpect(jsonPath("$.lastSeenAt").value(lastSeenAt));
    }

    @Test
    void changesRegisterWithoutChangingJava() throws Exception {
        String deviceBody = deviceBody();
        IotDeviceVO device = create(DEVICES, deviceBody, IotDeviceVO.class);
        String devicePath = DEVICES + "/" + device.id();
        mvc.perform(put(devicePath).contentType(APPLICATION_JSON).content(deviceBody.replace("测试电表", "新名称")))
                .andExpect(status().isOk());
        mvc.perform(get(devicePath)).andExpect(jsonPath("$.deviceName").value("新名称"));
        IotCollectTaskVO task = create(TASKS, taskBody(device.id(), 2000), IotCollectTaskVO.class);
        String taskPath = TASKS + "/" + task.id();
        // 此时设备只有任务、没有点位，仍需阻止删除。
        mvc.perform(delete(devicePath)).andExpect(status().isConflict());
        String pointsPath = devicePath + "/points";
        IotPointVO point = create(pointsPath, pointBody(task.id(), 0, "0.1"), IotPointVO.class);
        String pointPath = POINTS + "/" + point.id();
        mvc.perform(get(pointsPath)).andExpect(jsonPath("$[0].pointCode").value("TEST"));
        mvc.perform(post(taskPath + "/execute")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].rawHex").value("08 9D")).andExpect(jsonPath("$[0].value").value(220.5));

        // 保留同一个点位 ID，只更新数据库里的地址和比例，再执行同一个任务。
        mvc.perform(put(pointPath).contentType(APPLICATION_JSON).content(pointBody(task.id(), 1, "0.01")))
                .andExpect(status().isOk());
        mvc.perform(post(taskPath + "/execute")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].rawHex").value("02 0B")).andExpect(jsonPath("$[0].value").value(5.23))
                .andExpect(jsonPath("$[0].unit").value("A"));
        mvc.perform(delete(taskPath)).andExpect(status().isConflict());
        mvc.perform(delete(devicePath)).andExpect(status().isConflict());

        // 改为开关量并解除任务，重新查询，检查原来的数值配置真的从表中清空。
        mvc.perform(put(pointPath).contentType(APPLICATION_JSON).content("""
                {"pointCode":"TEST","pointName":"开关","functionCode":1,"registerAddress":0,"dataType":"BOOL"}
                """)).andExpect(status().isOk());
        mvc.perform(get(pointPath)).andExpect(status().isOk())
                .andExpect(jsonPath("$.collectTaskId").doesNotExist()).andExpect(jsonPath("$.byteOrder").doesNotExist())
                .andExpect(jsonPath("$.scaleFactor").doesNotExist()).andExpect(jsonPath("$.valueOffset").doesNotExist())
                .andExpect(jsonPath("$.unit").doesNotExist());
        mvc.perform(post(taskPath + "/execute")).andExpect(status().isConflict());
        mvc.perform(delete(taskPath)).andExpect(status().isNoContent());
        mvc.perform(delete(pointPath)).andExpect(status().isNoContent());
        mvc.perform(get(pointPath)).andExpect(status().isNotFound());
        mvc.perform(delete(devicePath)).andExpect(status().isNoContent());
        mvc.perform(get(devicePath)).andExpect(status().isNotFound());
    }

    @Test
    void rejectsInvalidRequestsAndCrossDeviceAssignment() throws Exception {
        String body = deviceBody();
        mvc.perform(post(DEVICES).contentType(APPLICATION_JSON).content(deviceBody(65536)))
                .andExpect(status().isBadRequest());
        IotDeviceVO device = create(DEVICES, body, IotDeviceVO.class);
        mvc.perform(post(DEVICES).contentType(APPLICATION_JSON).content(body)).andExpect(status().isConflict());
        String path = DEVICES + "/" + device.id() + "/points";
        mvc.perform(post(path).contentType(APPLICATION_JSON).content(pointBody(10L, 0, "1")))
                .andExpect(status().isBadRequest());
        mvc.perform(post(path).contentType(APPLICATION_JSON).content(pointBody(null, 0, "1").replace("UINT16", "BOOL")))
                .andExpect(status().isBadRequest());
        IotPointVO point = create(path, pointBody(null, 0, "0.1"), IotPointVO.class);
        mvc.perform(post(path).contentType(APPLICATION_JSON).content(pointBody(null, 1, "1")))
                .andExpect(status().isConflict());
        String pointPath = POINTS + "/" + point.id();
        mvc.perform(post(pointPath + "/read")).andExpect(status().isOk())
                .andExpect(jsonPath("$.value").value(220.5));
        mvc.perform(put(pointPath).contentType(APPLICATION_JSON).content(pointBody(null, 2, "1")))
                .andExpect(status().isOk());
        mvc.perform(post(pointPath + "/read")).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value(containsString("0x02")));
    }

    @Test
    void refusesDisabledConfigurationsAndReportsTimeout() throws Exception {
        // 只监听本机临时端口，不发送 Modbus 响应，模拟 TCP 已连接但请求超时。
        try (ServerSocket silent = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            String body = deviceBody(silent.getLocalPort());
            IotDeviceVO device = create(DEVICES, body, IotDeviceVO.class);
            String path = DEVICES + "/" + device.id();
            String taskJson = taskBody(device.id(), 250);
            IotCollectTaskVO task = create(TASKS, taskJson, IotCollectTaskVO.class);
            String execute = TASKS + "/" + task.id() + "/execute";
            String pointJson = pointBody(task.id(), 0, "0.1");
            IotPointVO point = create(path + "/points", disabled(pointJson), IotPointVO.class);
            mvc.perform(post(execute)).andExpect(status().isConflict());
            mvc.perform(put(POINTS + "/" + point.id()).contentType(APPLICATION_JSON).content(pointJson))
                    .andExpect(status().isOk());
            mvc.perform(put(path).contentType(APPLICATION_JSON).content(disabled(body))).andExpect(status().isOk());
            mvc.perform(post(execute)).andExpect(status().isConflict());
            mvc.perform(put(path).contentType(APPLICATION_JSON).content(body)).andExpect(status().isOk());
            mvc.perform(post(execute)).andExpect(status().isGatewayTimeout());
        }
    }

    private String disabled(String body) {
        return body.replace("}", ",\"enabled\":0}");
    }

    private <T> T create(String path, String body, Class<T> type) throws Exception {
        byte[] response = mvc.perform(post(path).contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsByteArray();
        return json.readValue(response, type);
    }

    private String deviceBody() {
        return deviceBody(1502);
    }

    private String deviceBody(int port) {
        return """
                {"deviceCode":"IT_%s","deviceName":"测试电表","deviceType":"METER",
                 "host":"127.0.0.1","port":%d,"unitId":1}
                """.formatted(UUID.randomUUID(), port);
    }

    private String taskBody(long deviceId, int timeoutMs) {
        return """
                {"deviceId":%d,"taskName":"测试任务","intervalMs":1000,"timeoutMs":%d,"retryCount":0}
                """.formatted(deviceId, timeoutMs);
    }

    private String pointBody(Long taskId, int address, String scale) {
        return """
                {"pointCode":"TEST","pointName":"测试点位","collectTaskId":%s,"functionCode":3,
                 "registerAddress":%d,"dataType":"UINT16","byteOrder":"ABCD","scaleFactor":%s,"valueOffset":0,"unit":"%s"}
                """.formatted(taskId, address, scale, address == 1 ? "A" : "V");
    }
}
