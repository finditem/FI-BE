package com.fmi.global.config;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.binder.jvm.ExecutorServiceMetrics;
import java.util.concurrent.Executor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * STOMP 메시지 처리 스레드와 연결 사용자 수를 Prometheus 지표로 등록한다.
 *
 * <ul>
 *   <li>executor_active_threads, executor_queued_tasks 등 {name="stomp.inbound" | "stomp.outbound"}
 *   <li>stomp_connected_users: 이 서버에 연결된 STOMP 사용자 수
 * </ul>
 */
@Slf4j
@Configuration
public class StompMetricsConfig {

    @Bean
    public ApplicationRunner stompMetricsBinder(
            MeterRegistry registry,
            @Qualifier("clientInboundChannelExecutor") Executor inbound,
            @Qualifier("clientOutboundChannelExecutor") Executor outbound,
            SimpUserRegistry userRegistry) {
        return args -> {
            bindExecutor(registry, inbound, "stomp.inbound");
            bindExecutor(registry, outbound, "stomp.outbound");
            Gauge.builder("stomp.connected.users", userRegistry, SimpUserRegistry::getUserCount)
                    .description("STOMP users connected to this instance")
                    .register(registry);
        };
    }

    // Spring 6.2는 채널 Executor 빈을 Executor 타입으로 선언하므로 실제 타입을 확인한 뒤 등록한다.
    private void bindExecutor(MeterRegistry registry, Executor executor, String name) {
        if (executor instanceof ThreadPoolTaskExecutor taskExecutor) {
            new ExecutorServiceMetrics(taskExecutor.getThreadPoolExecutor(), name, Tags.empty()).bindTo(registry);
            return;
        }
        log.warn("{} 지표를 등록하지 못했습니다. executor type={}", name, executor.getClass());
    }
}
