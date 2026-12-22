package com.maxqiu.iotlab.server.service;

import java.util.List;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;

import com.maxqiu.iotlab.server.dto.PointRequest;
import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.entity.IotPoint;
import com.maxqiu.iotlab.server.mapper.IotPointMapper;

import lombok.RequiredArgsConstructor;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;

@Service
@RequiredArgsConstructor
public class IotPointService extends ServiceImpl<IotPointMapper, IotPoint> {
    private final IotDeviceService devices;
    private final IotCollectTaskService tasks;
    private final ApplicationEventPublisher events;

    public IotPoint requirePoint(long id) {
        return requireExisting(getById(id));
    }

    private IotPoint requireExisting(IotPoint point) {
        if (point == null) {
            throw new ResponseStatusException(NOT_FOUND, "点位不存在");
        }
        if (point.getDeviceId() == null) {
            throw new ResponseStatusException(CONFLICT, "点位缺少所属设备");
        }
        return point;
    }

    public List<IotPoint> listForDevice(long deviceId) {
        devices.requireDevice(deviceId);
        return listByDeviceId(deviceId);
    }

    List<IotPoint> listByDeviceId(long deviceId) {
        LambdaQueryWrapper<IotPoint> query = new LambdaQueryWrapper<>();
        query.eq(IotPoint::getDeviceId, deviceId);
        query.orderByAsc(IotPoint::getId);
        return list(query);
    }

    public List<IotPoint> listEnabledForTask(long deviceId, long taskId) {
        LambdaQueryWrapper<IotPoint> query = new LambdaQueryWrapper<>();
        query.eq(IotPoint::getDeviceId, deviceId);
        query.eq(IotPoint::getCollectTaskId, taskId);
        query.eq(IotPoint::getEnabled, 1);
        query.orderByAsc(IotPoint::getRegisterAddress);
        query.orderByAsc(IotPoint::getId);
        return list(query);
    }

    boolean hasPointsForDevice(long deviceId) {
        LambdaQueryWrapper<IotPoint> query = new LambdaQueryWrapper<>();
        query.eq(IotPoint::getDeviceId, deviceId);
        return exists(query);
    }

    boolean hasPointsForTask(long taskId) {
        LambdaQueryWrapper<IotPoint> query = new LambdaQueryWrapper<>();
        query.eq(IotPoint::getCollectTaskId, taskId);
        return exists(query);
    }

    @Transactional
    public IotPoint createPoint(long deviceId, PointRequest request) {
        devices.lockDevice(deviceId);
        IotPoint point = buildPoint(deviceId, null, request);
        point.setDeviceId(deviceId);
        save(point);
        events.publishEvent(new CollectionScheduleChanged());
        return point;
    }

    @Transactional
    public IotPoint updatePoint(long id, PointRequest request) {
        LambdaQueryWrapper<IotPoint> query = new LambdaQueryWrapper<>();
        query.eq(IotPoint::getId, id);
        query.last("FOR UPDATE");
        IotPoint current = requireExisting(getOne(query));
        Long deviceId = current.getDeviceId();
        devices.lockDevice(deviceId);
        IotPoint changes = buildPoint(deviceId, id, request);

        // PUT 完整替换配置。实体默认跳过 null，需要显式清除已解除的任务和旧数值配置。
        LambdaUpdateWrapper<IotPoint> updateWrapper = new LambdaUpdateWrapper<>();
        updateWrapper.eq(IotPoint::getId, id);
        updateWrapper.eq(IotPoint::getDeviceId, deviceId);
        updateWrapper.set(changes.getCollectTaskId() == null, IotPoint::getCollectTaskId, null);
        updateWrapper.set(changes.getByteOrder() == null, IotPoint::getByteOrder, null);
        updateWrapper.set(changes.getScaleFactor() == null, IotPoint::getScaleFactor, null);
        updateWrapper.set(changes.getValueOffset() == null, IotPoint::getValueOffset, null);
        updateWrapper.set(changes.getUnit() == null, IotPoint::getUnit, null);
        if (!update(changes, updateWrapper)) {
            throw new ResponseStatusException(CONFLICT, "点位配置更新失败，请刷新后重试");
        }
        events.publishEvent(new CollectionScheduleChanged());
        return requirePoint(id);
    }

    private IotPoint buildPoint(Long deviceId, Long pointId, PointRequest request) {
        if (request.collectTaskId() != null) {
            IotCollectTask task = tasks.lockTask(request.collectTaskId());
            if (!deviceId.equals(task.getDeviceId())) {
                throw new ResponseStatusException(BAD_REQUEST, "点位和采集任务必须属于同一设备");
            }
        }
        String pointCode = request.pointCode().strip();
        LambdaQueryWrapper<IotPoint> query = new LambdaQueryWrapper<>();
        query.eq(IotPoint::getDeviceId, deviceId);
        query.eq(IotPoint::getPointCode, pointCode);
        query.ne(pointId != null, IotPoint::getId, pointId);
        if (exists(query)) {
            throw new ResponseStatusException(CONFLICT, "该设备已存在相同的点位编码");
        }

        IotPoint point = new IotPoint();
        point.setPointCode(pointCode);
        point.setPointName(request.pointName().strip());
        point.setCollectTaskId(request.collectTaskId());
        point.setFunctionCode(request.functionCode());
        point.setRegisterAddress(request.registerAddress());
        point.setDataType(request.dataType());
        point.setByteOrder(request.byteOrder());
        point.setScaleFactor(request.scaleFactor());
        point.setValueOffset(request.valueOffset());
        point.setUnit(request.unit());
        point.setEnabled(request.enabled());
        point.setWritable(request.writable());
        PointRules.readSpec(point);
        return point;
    }

    @Transactional
    public void deletePoint(long id) {
        if (!removeById(id)) {
            throw new ResponseStatusException(NOT_FOUND, "点位不存在");
        }
        events.publishEvent(new CollectionScheduleChanged());
    }
}
