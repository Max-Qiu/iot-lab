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

import com.maxqiu.iotlab.server.dto.PointRequest;
import com.maxqiu.iotlab.server.entity.IotPoint;
import com.maxqiu.iotlab.server.service.IotPointService;
import com.maxqiu.iotlab.server.service.MeterReadService;
import com.maxqiu.iotlab.server.vo.IotPointVO;
import com.maxqiu.iotlab.server.vo.ReadingVO;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;

import lombok.RequiredArgsConstructor;

/**
 * 设备点位表 前端控制器
 *
 * @author Max_Qiu
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class IotPointController {
    private final IotPointService points;
    private final MeterReadService reader;

    /**
     * 列出设备的所有点位
     * 按点位 ID 升序返回，包含未分配任务的点位。
     *
     * @folder 设备管理/点位
     * @param deviceId 所属设备 ID，示例为 1
     * @return 设备点位列表
     */
    @GetMapping("/devices/{deviceId}/points")
    @Validated
    public List<IotPointVO> list(@PathVariable @Positive long deviceId) {
        List<IotPoint> pointList = points.listForDevice(deviceId);
        return pointList.stream().map(IotPointVO::from).toList();
    }

    /**
     * 添加设备点位
     * 同一设备内的点位编码必须唯一。分配任务时，任务必须属于同一台设备。
     *
     * @folder 设备管理/点位
     * @param deviceId 所属设备 ID，示例为 1
     * @param request 点位读取和解码配置
     * @return 新建的点位
     */
    @PostMapping("/devices/{deviceId}/points")
    @ResponseStatus(HttpStatus.CREATED)
    @Validated
    public IotPointVO create(@PathVariable @Positive long deviceId, @Valid @RequestBody PointRequest request) {
        IotPoint point = points.createPoint(deviceId, request);
        return IotPointVO.from(point);
    }

    /**
     * 查询点位
     *
     * @folder 设备管理/点位
     * @param id 点位 ID，示例电压点位为 101
     * @return 点位的完整配置
     */
    @GetMapping("/points/{id}")
    @Validated
    public IotPointVO get(@PathVariable @Positive long id) {
        IotPoint point = points.requirePoint(id);
        return IotPointVO.from(point);
    }

    /**
     * 完整更新点位
     * 省略 collectTaskId 会解除任务分配。改为 BOOL 时应同时清空字节顺序、比例和偏移量。
     *
     * @folder 设备管理/点位
     * @param id 点位 ID
     * @param request 完整的点位配置
     * @return 更新后的点位
     */
    @PutMapping("/points/{id}")
    @Validated
    public IotPointVO update(@PathVariable @Positive long id, @Valid @RequestBody PointRequest request) {
        IotPoint point = points.updatePoint(id, request);
        return IotPointVO.from(point);
    }

    /**
     * 删除点位
     * 删除成功返回 204，无响应体。
     *
     * @folder 设备管理/点位
     * @param id 点位 ID
     */
    @DeleteMapping("/points/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Validated
    public void delete(@PathVariable @Positive long id) {
        points.deletePoint(id);
    }

    /**
     * 单点试读
     * 无需分配任务，超时为 2000 ms。示例点位 101 的数据字节为 08 9D，工程值为 220.5 V。
     *
     * @folder 设备管理/点位
     * @param id 点位 ID，示例为 101
     * @return 原始数据字节、工程值或开关状态及单位
     * @throws ModbusException 通信失败、超时或设备返回异常
     */
    @PostMapping("/points/{id}/read")
    @Validated
    public ReadingVO read(@PathVariable @Positive long id) throws ModbusException {
        ReadingVO reading = reader.readPoint(id);
        return reading;
    }
}
