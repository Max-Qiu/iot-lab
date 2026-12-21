package com.maxqiu.iotlab.server.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Positive;

import lombok.Getter;
import lombok.Setter;

/** 应用级调度资源配置。每台设备的周期和超时仍由数据库决定。 */
@Component
@ConfigurationProperties(prefix = "iot.collection")
@Validated
@Getter
@Setter
public class CollectionProperties {
    /** 是否启用自动采集，默认开启。关闭后仍可手动采集。 */
    private boolean enabled = true;

    /** 定期核对数据库配置的间隔，单位毫秒，默认 5000。 */
    @Positive
    private int refreshIntervalMs = 5000;

    /** 自动采集工作线程数，默认 5 个。 */
    @Positive
    private int workerThreads = 5;

    /** 工作池等待队列容量，单位为设备数，默认 64。 */
    @Positive
    private int queueCapacity = 64;

    /** 设备首次通信失败后的等待时间，单位毫秒，默认 500。 */
    @Positive
    private int initialBackoffMs = 500;

    /** 连续通信失败时退避时间的上限，单位毫秒，默认 30000。 */
    @Positive
    private int maxBackoffMs = 30000;

    @AssertTrue(message = "最大退避时间不能小于初始退避时间")
    public boolean isBackoffRangeValid() {
        return maxBackoffMs >= initialBackoffMs;
    }
}
