package com.maxqiu.iotlab.server.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import org.junit.jupiter.api.Test;

import com.maxqiu.iotlab.server.IotServerApplication;
import com.maxqiu.iotlab.server.entity.IotAlarmEvent;
import com.maxqiu.iotlab.server.entity.IotAlarmRule;
import com.maxqiu.iotlab.server.entity.IotCollectTask;
import com.maxqiu.iotlab.server.telemetry.HistoryBatchWriter;
import com.maxqiu.iotlab.server.telemetry.PointSample;
import com.maxqiu.iotlab.server.telemetry.RedisLatestValueStore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 关闭第一个 Spring 上下文后重新启动。只替换读表、历史和 Redis，保留真实调度、交付和 MySQL 事务。 */
class AlarmRestartIT {
    private final long pointId = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
    private final LocalDateTime start = LocalDateTime.parse("2026-12-24T00:00:00.123");

    @Test
    void resumesOneActiveEventAndSerializesConcurrentRecovery() throws Exception {
        IotAlarmRule rule = new IotAlarmRule();
        rule.setPointId(pointId);
        rule.setRuleName("重启恢复测试");
        rule.setOperator(">");
        rule.setThresholdValue(new BigDecimal("80"));
        rule.setRecoveryValue(new BigDecimal("75"));
        rule.setSeverity("WARNING");
        long eventId;
        try (ConfigurableApplicationContext first = startServer()) {
            first.getBean(IotAlarmRuleService.class).save(rule);
            try {
                IotCollectTask task = new IotCollectTask();
                task.setId(pointId);
                task.setDeviceId(6L);
                task.setIntervalMs(100);
                task.setRetryCount(0);
                CollectionAttempt attempt = new CollectionAttempt(List.of(sample(0, "81")), null);
                when(first.getBean(MeterReadService.class).collect(pointId)).thenReturn(attempt);
                first.getBean(CollectionScheduler.class).reconcile(List.of(task));
                IotAlarmEventService events = first.getBean(IotAlarmEventService.class);
                IotAlarmEvent active = await().atMost(5, TimeUnit.SECONDS).until(
                        () -> events.getActiveByRuleId(rule.getId()), (IotAlarmEvent event) -> event != null);
                eventId = active.getId();
            } catch (Exception | AssertionError failure) {
                first.getBean(CollectionScheduler.class).stop();
                cleanUp(first, rule.getId());
                throw failure;
            }
        }

        try (ConfigurableApplicationContext second = startServer()) {
            try {
                AlarmEvaluationService alarms = second.getBean(AlarmEvaluationService.class);
                IotAlarmEventService events = second.getBean(IotAlarmEventService.class);
                alarms.evaluate(List.of(sample(1, "85"), sample(2, "78")));
                assertThat(events.getActiveByRuleId(rule.getId()).getId()).isEqualTo(eventId);
                deliverTwice(alarms, sample(3, "75"));
                assertThat(events.getActiveByRuleId(rule.getId())).isNull();
                assertThat(events.getById(eventId).getRecoveredValue()).isEqualByComparingTo("75");
                alarms.evaluate(List.of(sample(0, "81")));
                assertThat(events.getActiveByRuleId(rule.getId())).isNull();
                deliverTwice(alarms, sample(4, "82"));
                assertThat(events.getActiveByRuleId(rule.getId()).getId()).isNotEqualTo(eventId);
                JdbcTemplate jdbc = second.getBean(JdbcTemplate.class);
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM iot_alarm_event WHERE rule_id = ?",
                        Integer.class, rule.getId())).isEqualTo(2);
            } finally {
                cleanUp(second, rule.getId());
            }
        }
    }

    private ConfigurableApplicationContext startServer() {
        SpringApplicationBuilder builder = new SpringApplicationBuilder(IotServerApplication.class, TestInputs.class);
        builder.web(WebApplicationType.NONE);
        return builder.run("--iot.collection.enabled=false");
    }

    private void cleanUp(ConfigurableApplicationContext context, long ruleId) {
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
        jdbc.update("DELETE FROM iot_alarm_event WHERE rule_id = ? AND point_id = ?", ruleId, pointId);
        jdbc.update("DELETE FROM iot_alarm_rule WHERE id = ? AND point_id = ?", ruleId, pointId);
    }

    private void deliverTwice(AlarmEvaluationService alarms, PointSample sample) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<?> first = pool.submit(() -> alarms.evaluate(List.of(sample)));
            Future<?> second = pool.submit(() -> alarms.evaluate(List.of(sample)));
            first.get(5, TimeUnit.SECONDS);
            second.get(5, TimeUnit.SECONDS);
        }
    }

    private PointSample sample(int offsetMs, String value) {
        return PointSample.good(6, pointId, new BigDecimal(value), null, start.plus(offsetMs, ChronoUnit.MILLIS));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestInputs {
        @Bean
        @Primary
        MeterReadService testReader() {
            return mock(MeterReadService.class);
        }

        @Bean
        @Primary
        HistoryBatchWriter testWriter() {
            return mock(HistoryBatchWriter.class);
        }

        @Bean
        @Primary
        RedisLatestValueStore testLatest() {
            return mock(RedisLatestValueStore.class);
        }
    }
}
