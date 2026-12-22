package com.watchwise.watchwise_api.platformimport.service.impl;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class ImportPublicationControlTest {

    @Test
    @DisplayName("[reportStagedItems] Should Make Live Progress Visible Without Database Reads Or Writes - When A Job Is Publishing")
    void shouldMakeLiveProgressVisibleWithoutDatabaseReadsOrWritesWhenAJobIsPublishing() {
        JdbcClient jdbc = mock(JdbcClient.class);
        ImportPublicationControl control = new ImportPublicationControl(jdbc);
        UUID owner = UUID.randomUUID();
        UUID job = UUID.randomUUID();

        control.beginPublication(job, owner);
        assertThat(control.stagedItems(job)).isZero();
        assertThat(control.isPublishingFor(owner)).isTrue();

        control.reportStagedItems(job, 27);
        assertThat(control.stagedItems(job)).isEqualTo(27L);
        verifyNoInteractions(jdbc);

        control.endPublication(job, owner);
        control.beginPublication(job, owner);
        assertThat(control.stagedItems(job)).isZero();
        verifyNoInteractions(jdbc);
    }
}
