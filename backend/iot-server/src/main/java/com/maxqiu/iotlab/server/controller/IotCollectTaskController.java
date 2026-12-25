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

import com.maxqiu.iotlab.protocol.ProtocolException;
import com.maxqiu.iotlab.server.dto.CollectTaskRequest;
import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.service.ConfigurationDeletionService;
import com.maxqiu.iotlab.server.service.IotCollectTaskService;
import com.maxqiu.iotlab.server.service.MeterReadService;
import com.maxqiu.iotlab.server.vo.IotCollectTaskVO;
import com.maxqiu.iotlab.server.vo.ReadingVO;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;

import lombok.RequiredArgsConstructor;

/**
 * 采集任务表 前端控制器
 *
 * @author Max_Qiu
 */
@RestController
@RequestMapping("/api/collect-tasks")
@RequiredArgsConstructor
public class IotCollectTaskController {
    private final IotCollectTaskService tasks;
    private final ConfigurationDeletionService deletionService;
    private final MeterReadService reader;

    /**
     * 查询采集任务
     * 按任务 ID 升序返回，包含已停用的任务。
     *
     * @folder 采集管理/采集任务
     * @return 采集任务列表
     */
    @GetMapping
    public List<IotCollectTaskVO> list() {
        List<IotCollectTask> taskList = tasks.listTasks();
        return taskList.stream().map(IotCollectTaskVO::from).toList();
    }

    /**
     * 创建采集任务
     * 保存采集策略，创建后可将同一设备的点位分配到该任务。
     *
     * @folder 采集管理/采集任务
     * @param request 所属设备、周期、超时及重试配置
     * @return 新建的任务
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public IotCollectTaskVO create(@Valid @RequestBody CollectTaskRequest request) {
        IotCollectTask task = tasks.createTask(request);
        return IotCollectTaskVO.from(task);
    }

    /**
     * 完整更新采集任务
     * 所属设备不可变。修改周期、停用或重新启用在事务提交后生效。
     *
     * @folder 采集管理/采集任务
     * @param id 采集任务 ID
     * @param request 原设备 ID、任务名称、周期、超时、重试次数及启用状态
     * @return 更新后的采集任务
     */
    @PutMapping("/{id}")
    @Validated
    public IotCollectTaskVO update(@PathVariable @Positive long id, @Valid @RequestBody CollectTaskRequest request) {
        IotCollectTask task = tasks.updateTask(id, request);
        return IotCollectTaskVO.from(task);
    }

    /**
     * 删除空任务
     * 请先解除所有点位与任务的关联。删除成功返回 204，无响应体。
     *
     * @folder 采集管理/采集任务
     * @param id 采集任务 ID
     */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Validated
    public void delete(@PathVariable @Positive long id) {
        deletionService.deleteTask(id);
    }

    /**
     * 手动执行一轮采集
     * 同功能码的连续点位合并读取，结果按地址和点位 ID 排序。设备和任务必须启用，任务至少有一个启用的点位。失败时终止本轮。
     *
     * @folder 采集管理/采集任务
     * @param id 采集任务 ID，示例为 10
     * @return 各点位的原始数据字节、工程值或开关状态及单位
     * @throws ProtocolException 通信失败、超时或设备返回异常
     */
    @PostMapping("/{id}/execute")
    @Validated
    public List<ReadingVO> execute(@PathVariable @Positive long id) throws ProtocolException {
        List<ReadingVO> readings = reader.execute(id);
        return readings;
    }
}
