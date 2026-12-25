package com.maxqiu.iotlab.server.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 本地演示的人工确认登记。
 *
 * @param acknowledgedBy 值班员手工填写的确认人姓名，最长 100 个字符
 */
public record AlarmAcknowledgeRequest(
        @NotBlank(message = "请填写确认人") @Size(max = 100, message = "确认人不能超过 100 个字符")
        @Pattern(regexp = "[^\\p{Cc}]*", message = "确认人不能包含控制字符") String acknowledgedBy) {
}
