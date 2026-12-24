package com.maxqiu.iotlab.server.service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;

import com.maxqiu.iotlab.server.entity.IotDeviceCommand;
import com.maxqiu.iotlab.server.entity.IotDeviceCommand.Status;
import com.maxqiu.iotlab.server.mapper.IotDeviceCommandMapper;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class IotDeviceCommandService extends ServiceImpl<IotDeviceCommandMapper, IotDeviceCommand> {
    /** 先独立提交唯一请求标识。只有提交成功的调用方可继续下发，网络操作期间不占用事务。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void register(IotDeviceCommand command) {
        if (!save(command)) {
            throw new IllegalStateException("命令登记失败");
        }
    }

    /** 只允许从待处理状态结束一次，避免旧结果覆盖已记录的回执。 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void complete(IotDeviceCommand command, Status status, String response) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
        LocalDateTime completedAt = now.isBefore(command.getRequestedAt()) ? command.getRequestedAt() : now;
        LambdaUpdateWrapper<IotDeviceCommand> updateWrapper = new LambdaUpdateWrapper<>();
        updateWrapper.eq(IotDeviceCommand::getId, command.getId());
        updateWrapper.eq(IotDeviceCommand::getStatus, Status.PENDING);
        updateWrapper.set(IotDeviceCommand::getStatus, status);
        updateWrapper.set(IotDeviceCommand::getResponse, response);
        updateWrapper.set(IotDeviceCommand::getCompletedAt, completedAt);
        if (!update(updateWrapper)) {
            throw new IllegalStateException("命令已结束或不存在");
        }
        command.setStatus(status);
        command.setResponse(response);
        command.setCompletedAt(completedAt);
    }

    /** 按幂等标识查回原命令，并发登记由唯一索引约束。 */
    public IotDeviceCommand getByRequestId(String requestId) {
        LambdaQueryWrapper<IotDeviceCommand> query = new LambdaQueryWrapper<>();
        query.eq(IotDeviceCommand::getRequestId, requestId);
        return getOne(query);
    }
}
