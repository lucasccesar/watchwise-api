package com.watchwise.watchwise_api.platformimport.service.impl;

import com.watchwise.watchwise_api.platformimport.entity.ImportItem;
import com.watchwise.watchwise_api.platformimport.model.ImportDecision;
import com.watchwise.watchwise_api.platformimport.model.ImportRecordKind;
import com.watchwise.watchwise_api.platformimport.repository.ImportItemRepository;
import com.watchwise.watchwise_api.platformimport.service.ImportExecutionContext;
import com.watchwise.watchwise_api.platformimport.service.ImportLedger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ImportPrePublicationValidatorTest {

    @Test
    @DisplayName("[validate] Should Collect All Review Issues Without Applying Items - When Several Batches Contain Late Conflicts")
    void shouldCollectAllReviewIssuesWithoutApplyingItemsWhenSeveralBatchesContainLateConflicts() {
        var context = new ImportExecutionContext(UUID.randomUUID(), UUID.randomUUID(), 1, 1,
                "TRAKT:ACCOUNT:test", UUID.randomUUID());
        var items = mock(ImportItemRepository.class);
        var diary = mock(WatchEventImportApplier.class);
        var collections = mock(CollectionImportApplier.class);
        var scopes = mock(WatchedSummaryImportApplier.class);
        var ledger = mock(ImportLedger.class);
        var transactions = mock(ImportUnitTransaction.class);
        var validator = new ImportPrePublicationValidator(items, diary, collections, scopes, ledger, transactions,
                new ObjectMapper(), Clock.fixed(Instant.parse("2026-12-22T12:00:00Z"), ZoneOffset.UTC));

        var first = item(context, ImportRecordKind.DIARY_EVENT, 0, null);
        var second = item(context, ImportRecordKind.DIARY_EVENT, 1, null);
        var list = item(context, ImportRecordKind.LIST_METADATA, 2, null);
        List<ImportItem> page = new ArrayList<>(List.of(first, second, list));
        for (int index = 3; index < 200; index++) {
            page.add(item(context, ImportRecordKind.DIARY_EVENT, index, ImportDecision.SKIP_ITEM));
        }
        var last = page.getLast();
        var scope = item(context, ImportRecordKind.WATCHED_SUMMARY, 200, ImportDecision.CONFIRM_WATCH_SCOPE);
        var expansion = item(context, ImportRecordKind.SERIES_EXPANSION, 201, null);
        var pageRequest = PageRequest.of(0, 200);
        when(items.findPublicationCandidatesAfter(context.jobId(), context.ownerId(), 1L,
                -1L, new UUID(0, 0), pageRequest)).thenReturn(page);
        when(items.findPublicationCandidatesAfter(context.jobId(), context.ownerId(), 1L,
                last.getOrdinal(), last.getId(), pageRequest)).thenReturn(List.of(scope, expansion));
        when(diary.validatePublicationPasses(context.ownerId(), List.of(first, second))).thenReturn(Map.of(
                first.getId(), "PASS_ASSIGNMENT_CONFLICT: First watch pass changed.",
                second.getId(), "PASS_ASSIGNMENT_CONFLICT: Second watch pass changed."));
        doThrow(new ListItemCountMismatchException(2, 1)).when(collections).validateDeclaredListCount(context, list);
        doThrow(new WatchedSummaryImportApplier.WatchScopeConfirmationException(
                "WATCH_SCOPE_SCHEDULE_CHANGED: The local calendar changed."))
                .when(scopes).validatePublicationScope(context.ownerId(), scope);

        assertThat(validator.validate(context)).extracting(ImportUnitTransaction.PublicationIssue::itemId)
                .containsExactly(first.getId(), second.getId(), list.getId(), scope.getId(), expansion.getId());
        assertThat(List.of(first, second, list, scope, expansion)).allSatisfy(item -> {
            assertThat(item.getOutcome()).isEqualTo("MATCHED");
            assertThat(item.getIssue()).isNull();
        });
        verifyNoInteractions(transactions);
    }

    private ImportItem item(ImportExecutionContext context, ImportRecordKind kind, long ordinal, ImportDecision decision) {
        return ImportItem.builder().id(UUID.randomUUID()).jobId(context.jobId()).planGeneration(context.planGeneration())
                .sourceNamespace(context.sourceNamespace()).sourceId("source-" + ordinal).objectKind("test")
                .normalizedKind(kind).ordinal(ordinal).outcome("MATCHED").decision(decision).payloadJson("{}").build();
    }
}
