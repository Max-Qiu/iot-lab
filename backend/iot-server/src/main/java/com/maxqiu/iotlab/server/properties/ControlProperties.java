package com.maxqiu.iotlab.server.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import lombok.Getter;
import lombok.Setter;

/** 本机模拟实验使用独立身份，凭据只通过运行环境提供。 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "iot.control")
public class ControlProperties {
    /** 服务端指定的操作者，最长 100 个字符，默认未配置时拒绝认证。 */
    private String username;

    /** 操作者专用 Bearer 令牌，默认未配置时拒绝认证。 */
    private String token;

    /** 是否授予该操作者写入模拟温控器的权限，默认关闭。 */
    private boolean writable = false;
}
