package com.maxqiu.iotlab.server.dto;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

/**
 * @param requestId 全局幂等请求标识，区分大小写，最长 64 个字符
 * @param pointId 请求的点位 ID
 * @param targetValue 请求写入的工程值，单位 ℃。可入库的越界值交由业务层拒绝并审计
 */
public record DeviceCommandRequest(
        @NotNull @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String requestId,
        @NotNull @Positive Long pointId,
        @NotNull @Digits(integer = 35, fraction = 30) BigDecimal targetValue) {
    /** 默认的整数绑定会截断小数，不能把 660012.5 当成白名单点位 660012。 */
    @JsonCreator
    public static DeviceCommandRequest fromJson(@JsonProperty("requestId") String requestId,
            @JsonProperty("pointId") BigDecimal pointId, @JsonProperty("targetValue") BigDecimal targetValue) {
        return new DeviceCommandRequest(requestId, pointId == null ? null : pointId.longValueExact(), targetValue);
    }
}
