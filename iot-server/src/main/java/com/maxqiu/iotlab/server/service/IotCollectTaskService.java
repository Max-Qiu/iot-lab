package com.maxqiu.iotlab.server.service;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;

import com.maxqiu.iotlab.server.dto.CollectTaskRequest;
import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.mapper.IotCollectTaskMapper;

import lombok.RequiredArgsConstructor;

import static org.springframework.http.HttpStatus.NOT_FOUND;

@Service
@RequiredArgsConstructor
public class IotCollectTaskService extends ServiceImpl<IotCollectTaskMapper, IotCollectTask> {
    private final IotDeviceService devices;

    public List<IotCollectTask> listTasks() {
        LambdaQueryWrapper<IotCollectTask> query = new LambdaQueryWrapper<>();
        query.orderByAsc(IotCollectTask::getId);
        return list(query);
    }

    public IotCollectTask requireTask(long id) {
        return requireExisting(getById(id));
    }

    IotCollectTask lockTask(long id) {
        LambdaQueryWrapper<IotCollectTask> query = new LambdaQueryWrapper<>();
        query.eq(IotCollectTask::getId, id);
        query.last("FOR UPDATE");
        return requireExisting(getOne(query));
    }

    private IotCollectTask requireExisting(IotCollectTask task) {
        if (task == null) {
            throw new ResponseStatusException(NOT_FOUND, "采集任务不存在");
        }
        return task;
    }

    boolean hasTasksForDevice(long deviceId) {
        LambdaQueryWrapper<IotCollectTask> query = new LambdaQueryWrapper<>();
        query.eq(IotCollectTask::getDeviceId, deviceId);
        return exists(query);
    }

    @Transactional
    public IotCollectTask createTask(CollectTaskRequest request) {
        devices.lockDevice(request.deviceId());
        IotCollectTask task = new IotCollectTask();
        task.setDeviceId(request.deviceId());
        task.setTaskName(request.taskName());
        task.setIntervalMs(request.intervalMs());
        task.setTimeoutMs(request.timeoutMs());
        task.setRetryCount(request.retryCount());
        task.setEnabled(request.enabled());
        save(task);
        return task;
    }
}
