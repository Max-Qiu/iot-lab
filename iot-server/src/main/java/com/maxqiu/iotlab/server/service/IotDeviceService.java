package com.maxqiu.iotlab.server.service;

import java.util.List;
import java.util.Objects;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;

import com.maxqiu.iotlab.server.dto.DeviceRequest;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.mapper.IotDeviceMapper;

import lombok.RequiredArgsConstructor;

import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;

@Service
@RequiredArgsConstructor
public class IotDeviceService extends ServiceImpl<IotDeviceMapper, IotDevice> {
    private final ApplicationEventPublisher events;

    public List<IotDevice> listDevices() {
        LambdaQueryWrapper<IotDevice> query = new LambdaQueryWrapper<>();
        query.orderByAsc(IotDevice::getId);
        return list(query);
    }

    public IotDevice requireDevice(long id) {
        return requireExisting(getById(id));
    }

    // 新增关联记录与删除设备都先锁定所属设备，避免检查通过后出现孤立记录。
    IotDevice lockDevice(long id) {
        LambdaQueryWrapper<IotDevice> query = new LambdaQueryWrapper<>();
        query.eq(IotDevice::getId, id);
        query.last("FOR UPDATE");
        return requireExisting(getOne(query));
    }

    private IotDevice requireExisting(IotDevice device) {
        if (device == null) {
            throw new ResponseStatusException(NOT_FOUND, "设备不存在");
        }
        return device;
    }

    public List<IotDevice> listByCode(String deviceCode) {
        LambdaQueryWrapper<IotDevice> query = new LambdaQueryWrapper<>();
        query.eq(IotDevice::getDeviceCode, deviceCode);
        return list(query);
    }

    @Transactional
    public IotDevice saveDevice(Long id, DeviceRequest request) {
        IotDevice previous = id == null ? null : lockDevice(id);
        String deviceCode = request.deviceCode().strip();
        LambdaQueryWrapper<IotDevice> query = new LambdaQueryWrapper<>();
        query.eq(IotDevice::getDeviceCode, deviceCode);
        query.ne(id != null, IotDevice::getId, id);
        if (exists(query)) {
            throw new ResponseStatusException(CONFLICT, "设备编码已存在");
        }

        // 只写入用户可编辑的配置，通信状态和最近响应时间由采集流程维护。
        IotDevice device = new IotDevice();
        device.setId(id);
        device.setDeviceCode(deviceCode);
        device.setDeviceName(request.deviceName().strip());
        device.setDeviceType(request.deviceType());
        device.setHost(request.host());
        device.setPort(request.port());
        device.setUnitId(request.unitId());
        device.setEnabled(request.enabled());
        if (id == null) {
            save(device);
        } else if (!updateById(device)) {
            throw new ResponseStatusException(CONFLICT, "设备配置更新失败");
        }
        IotDevice saved = requireDevice(device.getId());
        if (previous != null && connectionChanged(previous, saved)) {
            events.publishEvent(new DeviceConnectionChanged(saved.getId()));
        }
        return saved;
    }

    private boolean connectionChanged(IotDevice previous, IotDevice saved) {
        return !Objects.equals(previous.getHost(), saved.getHost())
                || !Objects.equals(previous.getPort(), saved.getPort())
                || !Objects.equals(previous.getUnitId(), saved.getUnitId())
                || !Objects.equals(previous.getEnabled(), saved.getEnabled());
    }

    /** 调用方已锁定设备并检查关联关系。 */
    void removeDevice(long deviceId) {
        if (!removeById(deviceId)) {
            throw new ResponseStatusException(CONFLICT, "设备删除失败");
        }
        events.publishEvent(new DeviceConnectionChanged(deviceId));
    }
}
