package com.maxqiu.iotlab.server.service;

import java.util.List;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;

import com.maxqiu.iotlab.server.dto.CollectTaskRequest;
import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.mapper.IotCollectTaskMapper;

import lombok.RequiredArgsConstructor;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;

@Service
@RequiredArgsConstructor
public class IotCollectTaskService extends ServiceImpl<IotCollectTaskMapper, IotCollectTask> {
    private final IotDeviceService devices;
    private final ApplicationEventPublisher events;

    List<IotCollectTask> listSchedulable() {
        return baseMapper.listSchedulable();
    }

    List<IotCollectTask> listEnabledForDevice(long deviceId) {
        LambdaQueryWrapper<IotCollectTask> query = new LambdaQueryWrapper<>();
        query.eq(IotCollectTask::getDeviceId, deviceId);
        query.eq(IotCollectTask::getEnabled, 1);
        query.gt(IotCollectTask::getIntervalMs, 0);
        return list(query);
    }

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
        if (!save(task)) {
            throw new ResponseStatusException(CONFLICT, "创建采集任务失败");
        }
        events.publishEvent(new CollectionScheduleChanged());
        return task;
    }

    @Transactional
    public IotCollectTask updateTask(long id, CollectTaskRequest request) {
        IotCollectTask current = lockTask(id);
        if (!request.deviceId().equals(current.getDeviceId())) {
            throw new ResponseStatusException(BAD_REQUEST, "采集任务不能更换所属设备");
        }
        LambdaUpdateWrapper<IotCollectTask> changes = new LambdaUpdateWrapper<>();
        changes.eq(IotCollectTask::getId, id);
        changes.eq(IotCollectTask::getDeviceId, request.deviceId());
        changes.set(IotCollectTask::getTaskName, request.taskName().strip());
        changes.set(IotCollectTask::getIntervalMs, request.intervalMs());
        changes.set(IotCollectTask::getTimeoutMs, request.timeoutMs());
        changes.set(IotCollectTask::getRetryCount, request.retryCount());
        changes.set(IotCollectTask::getEnabled, request.enabled());
        if (!update(changes)) {
            throw new ResponseStatusException(CONFLICT, "采集任务更新失败");
        }
        events.publishEvent(new CollectionScheduleChanged());
        return requireTask(id);
    }

    /** 删除服务已锁定任务并确认没有关联点位。 */
    void removeTask(long id) {
        if (!removeById(id)) {
            throw new ResponseStatusException(CONFLICT, "采集任务删除失败");
        }
        events.publishEvent(new CollectionScheduleChanged());
    }
}
