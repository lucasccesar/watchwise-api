package com.watchwise.watchwise_api.common.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Configuration
@EnableScheduling
public class SchedulingConfig {
    @Bean(defaultCandidate = false, destroyMethod = "shutdown")
    ScheduledExecutorService importWorkerScheduler() {
        return Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("import-worker").daemon().factory());
    }

    @Bean(defaultCandidate = false, destroyMethod = "shutdown")
    ScheduledExecutorService importRuntimeScheduler() {
        return Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("import-runtime").daemon().factory());
    }

    @Bean(defaultCandidate = false, destroyMethod = "shutdown")
    ExecutorService importRuntimeFetchExecutor() {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                4, 4, 30L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(32),
                Thread.ofPlatform().name("import-runtime-fetch-", 0).daemon().factory());
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }
}
