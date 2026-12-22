package com.maxqiu.iotlab.server.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import com.maxqiu.iotlab.server.properties.CollectionProperties;

@Configuration(proxyBeanMethods = false)
public class CollectionConfiguration {
    /** 定时线程只处理到期通知，取消旧周期时立即移除对应的定时任务。 */
    @Bean
    public ThreadPoolTaskScheduler collectionTimer() {
        ThreadPoolTaskScheduler timer = new ThreadPoolTaskScheduler();
        timer.setThreadNamePrefix("iot-timer-");
        timer.setPoolSize(1);
        timer.setRemoveOnCancelPolicy(true);
        return timer;
    }

    /** 使用默认拒绝策略，饱和时由调度器处理，避免定时线程代替工作线程执行网络请求。 */
    @Bean
    @DependsOn("historyBatchWriter") // 关闭时先等待在途采集交付，再排空历史队列。
    public ThreadPoolTaskExecutor collectionWorkers(CollectionProperties properties) {
        ThreadPoolTaskExecutor workers = new ThreadPoolTaskExecutor();
        workers.setThreadNamePrefix("iot-collector-");
        workers.setCorePoolSize(properties.getWorkerThreads());
        workers.setMaxPoolSize(properties.getWorkerThreads());
        workers.setQueueCapacity(properties.getQueueCapacity());
        workers.setWaitForTasksToCompleteOnShutdown(true);
        workers.setAwaitTerminationSeconds(10);
        return workers;
    }
}
