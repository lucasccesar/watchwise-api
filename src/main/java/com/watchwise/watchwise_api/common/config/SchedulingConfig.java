package com.watchwise.watchwise_api.common.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

@Configuration
@EnableScheduling
public class SchedulingConfig {
    @Bean(defaultCandidate = false, destroyMethod = "shutdown")
    ScheduledExecutorService importRuntimeScheduler() {
        return Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("import-runtime").daemon().factory());
    }
}
