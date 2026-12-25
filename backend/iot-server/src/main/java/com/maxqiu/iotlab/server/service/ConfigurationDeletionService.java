package com.maxqiu.iotlab.server.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import lombok.RequiredArgsConstructor;

import static org.springframework.http.HttpStatus.CONFLICT;

/** 删除设备或任务前锁定对应记录，让关联检查与新增关联遵循同一套加锁规则。 */
@Service
@RequiredArgsConstructor
public class ConfigurationDeletionService {
    private final IotDeviceService devices;
    private final IotCollectTaskService tasks;
    private final IotPointService points;

    @Transactional
    public void deleteDevice(long id) {
        devices.lockDevice(id);
        if (points.hasPointsForDevice(id) || tasks.hasTasksForDevice(id)) {
            throw new ResponseStatusException(CONFLICT, "请先删除设备关联的点位和采集任务");
        }
        devices.removeDevice(id);
    }

    @Transactional
    public void deleteTask(long id) {
        tasks.lockTask(id);
        if (points.hasPointsForTask(id)) {
            throw new ResponseStatusException(CONFLICT, "请先解除任务与点位的关联");
        }
        tasks.removeTask(id);
    }
}
