package com.watchwise.watchwise_api.common.idempotency;

import org.springframework.test.context.ContextConfiguration;
import com.watchwise_test.WatchwiseJpaTestApplication;
import com.watchwise.watchwise_api.common.exception.ConflictException;
import com.watchwise.watchwise_api.common.transaction.PostgresAdvisoryLock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ContextConfiguration(classes = WatchwiseJpaTestApplication.class)
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({UserActionExecutorImpl.class, PostgresAdvisoryLock.class})
class UserActionExecutorIntegrationTest {
    @Container static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }
    @Autowired UserActionExecutor executor;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    @Test void replaysSameScopedResultAndRejectsChangedPayload() {
        UUID owner = user();
        AtomicInteger executions = new AtomicInteger();
        UUID review = UUID.randomUUID();
        UserActionExecutor.ActionResult expected = new UserActionExecutor.ActionResult(List.of(review), 3);
        TransactionTemplate tx = new TransactionTemplate(transactions);
        UserActionExecutor.ActionResult first = tx.execute(s -> executor.execute(owner, UserActionOperation.CONTENT_REVIEW_PUBLICATION, "key", "hash", () -> {
            executions.incrementAndGet(); return expected;
        }));
        assertThat(first).isEqualTo(expected);
        UserActionExecutor.ActionResult replay = tx.execute(s -> executor.execute(owner, UserActionOperation.CONTENT_REVIEW_PUBLICATION, "key", "hash", () -> {
            executions.incrementAndGet(); return new UserActionExecutor.ActionResult(List.of(UUID.randomUUID()), 4);
        }));
        assertThat(replay).isEqualTo(expected);
        assertThat(executions).hasValue(1);
        assertThatThrownBy(() -> tx.execute(s -> executor.execute(owner, UserActionOperation.CONTENT_REVIEW_PUBLICATION, "key", "different", () -> expected)))
                .isInstanceOf(ConflictException.class);
        assertThat(jdbc.queryForObject("select count(*) from user_action_receipts where user_id = ?", Integer.class, owner)).isEqualTo(1);
    }

    @Test void rollbackDoesNotPublishReceipt() {
        UUID owner = user();
        TransactionTemplate tx = new TransactionTemplate(transactions);
        assertThatThrownBy(() -> tx.execute(s -> executor.execute(owner, UserActionOperation.DIARY_BULK, "rollback", "hash", () -> {
            throw new IllegalStateException("action failed");
        }))).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("select count(*) from user_action_receipts where user_id = ?", Integer.class, owner)).isZero();
    }

    @Test void concurrentPublicationsResolveToOneDurableReceipt() throws Exception {
        UUID owner = user();
        var committed = new UserActionExecutor.ActionResult(List.of(UUID.randomUUID()), 0);
        var tx = new TransactionTemplate(transactions);
        var firstEntered = new CountDownLatch(1);
        var secondStarted = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> tx.execute(s -> executor.execute(owner,
                    UserActionOperation.USER_LIST_PUBLICATION, "pending", "same", () -> {
                        firstEntered.countDown();
                        await(releaseFirst);
                        return committed;
                    })));
            try {
                await(firstEntered);
                var second = pool.submit(() -> tx.execute(s -> {
                    secondStarted.countDown();
                    return executor.execute(owner, UserActionOperation.USER_LIST_PUBLICATION, "pending", "same",
                            () -> { throw new AssertionError("A concurrent retry must not publish again"); });
                }));
                await(secondStarted);
                releaseFirst.countDown();
                assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(committed);
                assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(committed);
            } finally {
                releaseFirst.countDown();
            }
        }
        assertThat(jdbc.queryForObject("select count(*) from user_action_receipts where user_id = ?",
                Integer.class, owner)).isEqualTo(1);
    }

    @Test void transactionRollsBackBothReceiptAndPublicationWrite() {
        UUID owner = user();
        var tx = new TransactionTemplate(transactions);
        tx.executeWithoutResult(status -> {
            executor.execute(owner, UserActionOperation.PICKS_TEMPLATE_PUBLICATION, "atomic", "hash", () -> {
                jdbc.update("update users set name = 'Changed' where id = ?", owner);
                return new UserActionExecutor.ActionResult(List.of(UUID.randomUUID()), 0);
            });
            status.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("select name from users where id = ?", String.class, owner)).isEqualTo("Test");
        assertThat(jdbc.queryForObject("select count(*) from user_action_receipts where user_id = ?",
                Integer.class, owner)).isZero();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) throw new AssertionError("Publication barrier timed out");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError(ex);
        }
    }

    @Test void replaysSerializedResponsePayloadAndKeepsTheLegacyTwoArgumentResultConstructor() {
        UUID owner = user();
        UUID event = UUID.randomUUID();
        String responseJson = "{\"events\":[{\"diaryEntryId\":\"" + event + "\"}],\"completions\":[]}";
        UserActionExecutor.ActionResult expected = new UserActionExecutor.ActionResult(List.of(event), 7, responseJson);
        TransactionTemplate tx = new TransactionTemplate(transactions);

        UserActionExecutor.ActionResult first = tx.execute(s -> executor.execute(
                owner, UserActionOperation.DIARY_BULK, "bulk-key", "bulk-hash", () -> expected));
        UserActionExecutor.ActionResult replay = tx.execute(s -> executor.execute(
                owner, UserActionOperation.DIARY_BULK, "bulk-key", "bulk-hash",
                () -> new UserActionExecutor.ActionResult(List.of(UUID.randomUUID()), 8, "different")));

        assertThat(first).isEqualTo(expected);
        assertThat(replay).isEqualTo(expected);
        UserActionExecutor.ActionResult legacy = new UserActionExecutor.ActionResult(List.of(event), 7);
        assertThat(legacy.resourceIds()).containsExactly(event);
        assertThat(legacy.version()).isEqualTo(7);
        assertThat(legacy.responseJson()).isNull();
    }

    @Test void replaysLegacyReceiptJsonWithoutAResponsePayload() {
        UUID owner = user();
        UUID event = UUID.randomUUID();
        jdbc.update("""
                insert into user_action_receipts
                    (id, user_id, operation, idempotency_key, request_hash, result_json)
                values (?, ?, 'DIARY_BULK', 'legacy-bulk-key', 'legacy-hash', ?)
                """, UUID.randomUUID(), owner,
                "{\"resourceIds\":[\"" + event + "\"],\"version\":7}");
        TransactionTemplate tx = new TransactionTemplate(transactions);

        UserActionExecutor.ActionResult replay = tx.execute(s -> executor.execute(
                owner, UserActionOperation.DIARY_BULK, "legacy-bulk-key", "legacy-hash",
                () -> { throw new AssertionError("A legacy receipt must replay without re-running the action"); }));

        assertThat(replay.resourceIds()).containsExactly(event);
        assertThat(replay.version()).isEqualTo(7);
        assertThat(replay.responseJson()).isNull();
    }

    private UUID user() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into users(id, username, email, password, profile_picture, name) values (?, ?, ?, 'hash', 'picture', 'Test')", id, id.toString(), id + "@example.com");
        return id;
    }
}
