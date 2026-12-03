package com.fmi.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.fmi.support.IntegrationTestSupport;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class StompMetricsConfigTest extends IntegrationTestSupport {

    @Autowired
    private MeterRegistry registry;

    @Test
    void STOMP_처리_스레드와_연결_사용자_지표를_등록한다() {
        assertThat(registry.find("executor.active").tag("name", "stomp.inbound").gauge())
                .isNotNull();
        assertThat(registry.find("executor.queued").tag("name", "stomp.inbound").gauge())
                .isNotNull();
        assertThat(registry.find("executor.active")
                        .tag("name", "stomp.outbound")
                        .gauge())
                .isNotNull();
        assertThat(registry.find("stomp.connected.users").gauge()).isNotNull();
    }
}
