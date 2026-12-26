package com.maxqiu.iotlab.server.telemetry;

import java.time.LocalDateTime;
import java.util.List;

/** 历史存储以采集样本为边界，调用方无需了解具体数据库的实体和分页实现。 */
public interface PointHistoryStore {
    /** 按样本 ID 幂等写入，重复交付保留首次写入的内容，空批次不操作。 */
    void writeBatch(List<PointSample> samples);

    /** 查询点位在毫秒区间 [from, to) 内的样本，按采集时间倒序，同毫秒稳定排序，偏移从 0 开始。 */
    List<PointSample> findByPoint(long pointId, LocalDateTime from, LocalDateTime to, long offset, int limit);

    /** 统计与明细查询相同的 [from, to) 区间内的全部样本，包含失败记录。 */
    long countByPoint(long pointId, LocalDateTime from, LocalDateTime to);

    /** 按北京时间的自然分钟升序汇总 [from, to) 内的有效数值。没有有效数值的分钟不返回。 */
    List<PointMinuteStats> summarizeByMinute(long pointId, LocalDateTime from, LocalDateTime to);
}
