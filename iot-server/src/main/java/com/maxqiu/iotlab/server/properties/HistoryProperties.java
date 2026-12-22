package com.maxqiu.iotlab.server.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Positive;

import lombok.Getter;
import lombok.Setter;

/** 历史样本缓冲配置，独立于设备采集周期和采集工作池。 */
@Component
@ConfigurationProperties(prefix = "iot.history")
@Validated
@Getter
@Setter
public class HistoryProperties {
    /** 等待写入的队列容量，单位为样本条数，默认 10000 条。 */
    @Positive
    private int queueCapacity = 10000;

    /** 单次写入的最大样本条数，默认 200 条。 */
    @Positive
    private int batchSize = 200;

    /** 从批内首条样本入队开始计算的最长凑批时间，单位毫秒，默认 1000。 */
    @Positive
    private int maxWaitMs = 1000;

    /** 关闭时等待历史写入线程排空余量的时间上限，单位毫秒，默认 10000。 */
    @Positive
    private int shutdownTimeoutMs = 10000;
}
