package com.maxqiu.iotlab.server;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@MapperScan("com.maxqiu.iotlab.server.mapper")
public class IotServerApplication {
    public static void main(String[] args) {
        SpringApplication.run(IotServerApplication.class, args);
    }
}
