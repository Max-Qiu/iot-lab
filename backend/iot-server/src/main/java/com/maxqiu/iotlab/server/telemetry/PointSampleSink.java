package com.maxqiu.iotlab.server.telemetry;

import java.util.List;

/** 接收一次自动采集的最终样本。不同设备可能并发交付，接收器应保证线程安全。 */
@FunctionalInterface
public interface PointSampleSink {
    /** 样本列表不可修改，按任务点位顺序排列，重试中的临时结果不交付。 */
    void accept(List<PointSample> samples);
}
