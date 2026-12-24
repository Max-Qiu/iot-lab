package com.maxqiu.iotlab.server.vo;

import java.util.List;

import com.maxqiu.iotlab.server.service.AlarmService.AlarmPage;

/**
 * @param page 页码，从 1 开始
 * @param size 每页条数
 * @param total 符合条件的事件总数
 * @param records 当前页事件，超出末页时为空列表
 */
public record AlarmPageVO(int page, int size, long total, List<AlarmVO> records) {
    public static AlarmPageVO from(AlarmPage result) {
        List<AlarmVO> records = result.records().stream().map(AlarmVO::from).toList();
        return new AlarmPageVO(result.page(), result.size(), result.total(), records);
    }
}
