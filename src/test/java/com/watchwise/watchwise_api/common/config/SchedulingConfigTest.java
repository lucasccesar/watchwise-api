package com.watchwise.watchwise_api.common.config;

import com.watchwise.watchwise_api.platformimport.service.impl.ImportWorker;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class SchedulingConfigTest {

    @Test
    @DisplayName("[importWorkerScheduler] Should Run Import Work On A Dedicated Daemon Thread - When Runtime Backfill Has Its Own Scheduler")
    void shouldRunImportWorkOnDedicatedDaemonThreadWhenRuntimeBackfillHasItsOwnScheduler() throws Exception {
        SchedulingConfig config = new SchedulingConfig();
        try (ScheduledExecutorService worker = config.importWorkerScheduler();
             ScheduledExecutorService runtime = config.importRuntimeScheduler()) {
            assertThat(worker).isNotSameAs(runtime);
            Thread workerThread = worker.submit(Thread::currentThread).get(5, TimeUnit.SECONDS);
            Thread runtimeThread = runtime.submit(Thread::currentThread).get(5, TimeUnit.SECONDS);
            assertThat(workerThread).isNotSameAs(runtimeThread);
            assertThat(workerThread.getName()).isEqualTo("import-worker");
            assertThat(runtimeThread.getName()).isEqualTo("import-runtime");
            assertThat(workerThread.isDaemon()).isTrue();
            assertThat(runtimeThread.isDaemon()).isTrue();
        }

        for (String beanName : new String[]{"importWorkerScheduler", "importRuntimeScheduler"}) {
            Bean bean = SchedulingConfig.class.getDeclaredMethod(beanName).getAnnotation(Bean.class);
            assertThat(bean.defaultCandidate()).isFalse();
            assertThat(bean.destroyMethod()).isEqualTo("shutdown");
        }

        Scheduled schedule = ImportWorker.class.getMethod("runScheduled").getAnnotation(Scheduled.class);
        assertThat(schedule.scheduler()).isEqualTo("importWorkerScheduler");
    }
}
