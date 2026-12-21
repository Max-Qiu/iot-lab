package com.maxqiu.iotlab.server.telemetry;

import java.util.List;

import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/** 学习阶段只记录日志，避免把持续采集的样本无限保留在内存里。 */
@Component
@Slf4j
public class LoggingPointSampleSink implements PointSampleSink {
    @Override
    public void accept(List<PointSample> samples) {
        log.debug("采集样本 {}", samples);
    }
}
