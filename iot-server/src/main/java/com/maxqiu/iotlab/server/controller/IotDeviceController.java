package com.maxqiu.iotlab.server.controller;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.digitalpetri.modbus.exceptions.ModbusException;

import com.maxqiu.iotlab.server.dto.DeviceRequest;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.service.ConfigurationDeletionService;
import com.maxqiu.iotlab.server.service.IotDeviceService;
import com.maxqiu.iotlab.server.service.MeterReadService;
import com.maxqiu.iotlab.server.vo.ConnectionResultVO;
import com.maxqiu.iotlab.server.vo.IotDeviceVO;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;

import lombok.RequiredArgsConstructor;

/**
 * 设备表 前端控制器
 *
 * @author Max_Qiu
 */
@RestController
@RequestMapping("/api/devices")
@RequiredArgsConstructor
public class IotDeviceController {
    private final IotDeviceService devices;
    private final ConfigurationDeletionService deletionService;
    private final MeterReadService reader;

    /**
     * 查询所有设备
     * 按设备 ID 升序返回，包含已停用的设备。
     *
     * @folder 设备管理/设备
     * @return 设备列表
     */
    @GetMapping
    public List<IotDeviceVO> list() {
        List<IotDevice> deviceList = devices.listDevices();
        return deviceList.stream().map(IotDeviceVO::from).toList();
    }

    /**
     * 查询设备
     *
     * @folder 设备管理/设备
     * @param id 设备 ID，示例为 1
     * @return 设备连接参数和通信状态
     */
    @GetMapping("/{id}")
    @Validated
    public IotDeviceVO get(@PathVariable @Positive long id) {
        IotDevice device = devices.requireDevice(id);
        return IotDeviceVO.from(device);
    }

    /**
     * 创建设备
     * 设备编码全局唯一，接口只保存配置。
     *
     * @folder 设备管理/设备
     * @param request 设备基本信息与 Modbus TCP 连接参数
     * @return 新建的设备
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public IotDeviceVO create(@Valid @RequestBody DeviceRequest request) {
        IotDevice device = devices.saveDevice(null, request);
        return IotDeviceVO.from(device);
    }

    /**
     * 完整更新设备
     * 通信状态和最近响应时间由服务端维护。
     *
     * @folder 设备管理/设备
     * @param id 设备 ID
     * @param request 完整的设备配置
     * @return 更新后的设备
     */
    @PutMapping("/{id}")
    @Validated
    public IotDeviceVO update(@PathVariable @Positive long id, @Valid @RequestBody DeviceRequest request) {
        IotDevice device = devices.saveDevice(id, request);
        return IotDeviceVO.from(device);
    }

    /**
     * 删除无关联的设备
     * 设备仍关联点位或任务时返回 409，删除成功返回 204，无响应体。
     *
     * @folder 设备管理/设备
     * @param id 设备 ID
     */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Validated
    public void delete(@PathVariable @Positive long id) {
        deletionService.deleteDevice(id);
    }

    /**
     * 测试 TCP 连接
     * 验证主机和端口是否可连接，超时为 2000 ms。请通过单点试读验证 Unit ID 和寄存器地址。
     *
     * @folder 设备管理/设备
     * @param id 设备 ID，示例为 1
     * @return 设备 ID 和连接结果
     * @throws ModbusException 连接失败或超时
     */
    @PostMapping("/{id}/test-connection")
    @Validated
    public ConnectionResultVO testConnection(@PathVariable @Positive long id) throws ModbusException {
        ConnectionResultVO connection = reader.testConnection(id);
        return connection;
    }
}
