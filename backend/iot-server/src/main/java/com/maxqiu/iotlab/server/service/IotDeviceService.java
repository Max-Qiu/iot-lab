package com.maxqiu.iotlab.server.service;

import java.util.List;
import java.util.Objects;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;

import com.maxqiu.iotlab.server.dto.DeviceRequest;
import com.maxqiu.iotlab.server.entity.IotDevice;
import com.maxqiu.iotlab.server.mapper.IotDeviceMapper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;

@Service
@RequiredArgsConstructor
@Slf4j
public class IotDeviceService extends ServiceImpl<IotDeviceMapper, IotDevice> {
    private final ApplicationEventPublisher events;

    long countOnline() {
        LambdaQueryWrapper<IotDevice> query = new LambdaQueryWrapper<>();
        query.eq(IotDevice::getEnabled, 1);
        query.eq(IotDevice::getStatus, "ONLINE");
        return count(query);
    }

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
        boolean endpointChanged = previous != null && endpointChanged(previous, device);
        boolean reset = previous != null
                && (endpointChanged || !Objects.equals(previous.getEnabled(), device.getEnabled()));
        if (id == null) {
            save(device);
        } else {
            LambdaUpdateWrapper<IotDevice> update = new LambdaUpdateWrapper<>();
            update.eq(IotDevice::getId, id);
            if (reset) {
                // 停用后不再代表在线或离线。仅切换目标时才清除属于旧设备的时间。
                update.setIncrBy(IotDevice::getConnectionVersion, 1L);
                update.set(IotDevice::getStatus, "UNKNOWN");
                update.set(IotDevice::getConsecutiveFailureCount, 0L);
                update.set(IotDevice::getLastError, null);
                update.set(endpointChanged, IotDevice::getLastSeenAt, null);
                update.set(endpointChanged, IotDevice::getLastSuccessAt, null);
            }
            if (!update(device, update)) {
                throw new ResponseStatusException(CONFLICT, "设备配置更新失败");
            }
        }
        IotDevice saved = requireDevice(device.getId());
        if (reset) {
            events.publishEvent(new DeviceConnectionChanged(saved.getId()));
        }
        return saved;
    }

    private boolean endpointChanged(IotDevice previous, IotDevice saved) {
        return !Objects.equals(previous.getHost(), saved.getHost())
                || !Objects.equals(previous.getPort(), saved.getPort())
                || !Objects.equals(previous.getUnitId(), saved.getUnitId());
    }

    /** 同一设备在会话锁内串行写入，配置版本挡住停用后重新启用或地址改回时的旧响应。 */
    void recordRead(IotDevice device, DeviceReadState state) {
        LambdaUpdateWrapper<IotDevice> update = new LambdaUpdateWrapper<>();
        update.eq(IotDevice::getId, device.getId());
        update.eq(IotDevice::getEnabled, 1);
        update.eq(IotDevice::getConnectionVersion, device.getConnectionVersion());
        update.eq(IotDevice::getHost, device.getHost());
        update.eq(IotDevice::getPort, device.getPort());
        update.eq(IotDevice::getUnitId, device.getUnitId());
        boolean responded = state.getLastSeenAt() != null;
        boolean failed = state.getLastError() != null;
        update.set(IotDevice::getStatus, failed ? "OFFLINE" : "ONLINE");
        update.set(responded, IotDevice::getLastSeenAt, state.getLastSeenAt());
        update.set(state.getLastSuccessAt() != null, IotDevice::getLastSuccessAt, state.getLastSuccessAt());
        update.set(IotDevice::getLastError, state.getLastError());
        if (responded) {
            // 先收到有效响应、随后另一块超时，连续失败从本次中断重新计数。
            update.set(IotDevice::getConsecutiveFailureCount, failed ? 1L : 0L);
        } else {
            update.setIncrBy(IotDevice::getConsecutiveFailureCount, 1L);
        }
        if (!update(update)) {
            log.debug("设备 {} 的状态未变或连接配置已变化，未写入新的通信状态", device.getId());
        }
    }

    /** 调用方已锁定设备并检查关联关系。 */
    void removeDevice(long deviceId) {
        if (!removeById(deviceId)) {
            throw new ResponseStatusException(CONFLICT, "设备删除失败");
        }
        events.publishEvent(new DeviceConnectionChanged(deviceId));
    }
}
