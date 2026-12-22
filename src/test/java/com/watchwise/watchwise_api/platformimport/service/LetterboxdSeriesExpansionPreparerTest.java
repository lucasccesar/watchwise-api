package com.watchwise.watchwise_api.platformimport.service;

import com.watchwise.watchwise_api.content.dto.MediaReference;
import com.watchwise.watchwise_api.diarycompletion.model.EpisodeCoordinate;
import com.watchwise.watchwise_api.platformimport.entity.ImportItem;
import com.watchwise.watchwise_api.platformimport.model.ConfirmedWatchScopeSnapshot;
import com.watchwise.watchwise_api.platformimport.model.ImportRecordKind;
import com.watchwise.watchwise_api.platformimport.repository.ImportItemRepository;
import com.watchwise.watchwise_api.platformimport.service.impl.LetterboxdSeriesExpansionApplier;
import com.watchwise.watchwise_api.platformimport.service.impl.LetterboxdSeriesExpansionPlanner;
import com.watchwise.watchwise_api.platformimport.service.impl.LetterboxdSeriesExpansionPreparer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.ArgumentCaptor;

@ExtendWith(MockitoExtension.class)
class LetterboxdSeriesExpansionPreparerTest {

    private static final Instant NOW = Instant.parse("2026-12-22T12:00:00Z");

    @Mock private ImportItemRepository itemRepository;
    @Mock private LetterboxdSeriesExpansionPlanner planner;
    @Mock private LetterboxdSeriesExpansionApplier applier;

    @Test
    @DisplayName("[LetterboxdSeriesExpansionPreparer.prepare] Should Refresh Prepared Scope - When Legacy Expansion Scope Is Stale")
    void shouldRefreshPreparedScopeWhenLegacyExpansionScopeIsStale() {
        UUID ownerId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        ImportExecutionContext context = new ImportExecutionContext(ownerId, jobId, 4, 7,
                "letterboxd:account", UUID.randomUUID());
        ImportItem parent = ImportItem.builder().id(UUID.randomUUID()).jobId(jobId).planGeneration(7)
                .normalizedKind(ImportRecordKind.SERIES_EXPANSION).sourceNamespace(context.sourceNamespace())
                .objectKind("diary_event").sourceId("letterboxd://series/42").outcome("EXPANSION_PREPARED")
                .ordinal(3).build();
        ConfirmedWatchScopeSnapshot scope = new ConfirmedWatchScopeSnapshot(MediaReference.series("42"),
                "sha256:frozen", NOW.plusSeconds(3600), true,
                List.of(new EpisodeCoordinate(1, 1), new EpisodeCoordinate(1, 2)), false, 0);
        when(itemRepository.findHistoryRowsAfter(eq(jobId), eq(ownerId), eq(7L), any(), any(),
                eq(-1L), eq(new UUID(0, 0)), any(Pageable.class))).thenReturn(List.of(parent));
        when(applier.hasPreparedPlan(parent)).thenReturn(true);
        when(applier.hasFreshPreparedScope(parent, NOW)).thenReturn(false);
        when(planner.hasSeriesTarget(parent)).thenReturn(true);
        when(planner.prepareFrozenScope(ownerId, parent, NOW)).thenReturn(scope);
        when(applier.refreshPreparedScope(context, parent.getId(), scope)).thenReturn(true);
        LetterboxdSeriesExpansionPreparer preparer = new LetterboxdSeriesExpansionPreparer(itemRepository,
                planner, applier, Clock.fixed(NOW, ZoneOffset.UTC));

        long issues = preparer.prepare(context);

        assertThat(issues).isZero();
        ArgumentCaptor<Collection<String>> outcomes = ArgumentCaptor.forClass(Collection.class);
        verify(itemRepository).findHistoryRowsAfter(eq(jobId), eq(ownerId), eq(7L), any(), outcomes.capture(),
                eq(-1L), eq(new UUID(0, 0)), any(Pageable.class));
        assertThat(outcomes.getValue()).contains("EXPANSION_PREPARED");
        verify(planner).prepareFrozenScope(ownerId, parent, NOW);
        verify(applier).refreshPreparedScope(context, parent.getId(), scope);
        verify(planner, never()).plan(any(), any(), any());
        verify(applier, never()).stageForPreview(any(), any(), any());
        verify(applier, never()).markPreparedScopeReviewIssue(any(), any(), any());
    }
}
