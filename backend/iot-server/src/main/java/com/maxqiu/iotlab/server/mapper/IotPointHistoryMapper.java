package com.maxqiu.iotlab.server.mapper;

import java.util.List;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Constants;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.session.ResultHandler;

import com.maxqiu.iotlab.server.entity.IotPointHistory;

public interface IotPointHistoryMapper extends BaseMapper<IotPointHistory> {
    void insertSamples(@Param("rows") List<IotPointHistory> rows);

    void scanNumbers(@Param(Constants.WRAPPER) LambdaQueryWrapper<IotPointHistory> query,
                     ResultHandler<IotPointHistory> handler);
}
