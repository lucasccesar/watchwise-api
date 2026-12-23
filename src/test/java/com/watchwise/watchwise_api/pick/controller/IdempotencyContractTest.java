package com.watchwise.watchwise_api.pick.controller;

import com.watchwise.watchwise_api.pick.support.PicksDomainIntegrationSupport;
import com.watchwise.watchwise_api.user.entity.User;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class IdempotencyContractTest extends PicksDomainIntegrationSupport {

    @Test
    void shouldReplaySingleDiaryCreationAndRejectChangedPayload() throws Exception {
        String key = UUID.randomUUID().toString();
        String body = """
                {"content":{"type":"MOVIE","tmdbId":"550"},"watchedDate":"%s"}
                """.formatted(LocalDate.now().minusDays(1));
        mvc.perform(post("/diary").cookie(access(owner)).header("Idempotency-Key", key)
                        .contentType("application/json").content(body))
                .andExpect(status().isForbidden());
        MvcResult first = create(owner, "/diary", body, key);
        assertThat(create(owner, "/diary", body, key).getResponse().getContentAsString())
                .isEqualTo(first.getResponse().getContentAsString());
        mvc.perform(authenticated(owner, HttpMethod.POST, "/diary", body.replace("550", "680"))
                        .header("Idempotency-Key", key))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM diary_entries", Long.class)).isEqualTo(1);

        mvc.perform(authenticated(owner, HttpMethod.PATCH, "/diary/" + id(first, "$.entry.id"),
                        "{\"comment\":\"Updated\"}").header("Prefer", "return=minimal"))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Preference-Applied", "return=minimal"))
                .andExpect(content().string(""));
    }

    @Test
    void shouldReplayPicksWithoutCreatingADuplicateAndIsolateKeysByAccount() throws Exception {
        var template = template();
        String path = "/picks-templates/" + template.id() + "/picks";
        String body = """
                {"visibility":"PUBLIC","selections":[{"categoryId":"%s","target":{"personTmdbId":"42"}}]}
                """.formatted(template.person());
        String key = UUID.randomUUID().toString();
        MvcResult first = create(owner, path, body, key);
        assertThat(create(owner, path, body, key).getResponse().getContentAsString())
                .isEqualTo(first.getResponse().getContentAsString());
        assertThat(picks.count()).isEqualTo(1);
        assertThat(id(create(other, path, body, key), "$.id")).isNotEqualTo(id(first, "$.id"));
        assertThat(picks.count()).isEqualTo(2);
    }

    @Test
    void shouldReplayListAndReportWritesAndRecheckBlockedCommentAccess() throws Exception {
        MvcResult list = create(owner, "/users/me/lists", "{\"name\":\"Public reviews\"}", UUID.randomUUID().toString());
        String listId = id(list, "$.id").toString();
        String items = "/lists/" + listId + "/items";
        String itemKey = UUID.randomUUID().toString();
        String item = "{\"content\":{\"type\":\"MOVIE\",\"tmdbId\":\"550\"}}";
        MvcResult firstItem = create(owner, items, item, itemKey);
        assertThat(create(owner, items, item, itemKey).getResponse().getContentAsString())
                .isEqualTo(firstItem.getResponse().getContentAsString());
        String batch = "{\"items\":[{\"type\":\"MOVIE\",\"tmdbId\":\"680\"}]}";
        String batchKey = UUID.randomUUID().toString();
        assertThat(create(owner, items + "/bulk", batch, batchKey).getResponse().getContentAsString())
                .isEqualTo(create(owner, items + "/bulk", batch, batchKey).getResponse().getContentAsString());
        mvc.perform(authenticated(owner, HttpMethod.PATCH, items + "/" + id(firstItem, "$.id"),
                        "{\"description\":\"Updated\"}").header("Prefer", "return=minimal"))
                .andExpect(status().isNoContent()).andExpect(header().string("Preference-Applied", "return=minimal"));

        String reportKey = UUID.randomUUID().toString();
        String report = "{\"targetType\":\"USER\",\"targetId\":\"%s\",\"reason\":\"OTHER\"}".formatted(owner.getId());
        assertThat(create(other, "/reports", report, reportKey).getResponse().getContentAsString())
                .isEqualTo(create(other, "/reports", report, reportKey).getResponse().getContentAsString());
        mvc.perform(authenticated(other, HttpMethod.POST, "/reports", report.replace("OTHER", "HATE_SPEECH"))
                        .header("Idempotency-Key", reportKey))
                .andExpect(status().isConflict());

        String commentPath = "/lists/" + listId + "/comments";
        String comment = "{\"text\":\"Public comment\"}";
        String commentKey = UUID.randomUUID().toString();
        assertThat(create(other, commentPath, comment, commentKey).getResponse().getContentAsString())
                .isEqualTo(create(other, commentPath, comment, commentKey).getResponse().getContentAsString());
        mvc.perform(authenticated(owner, HttpMethod.POST, "/users/me/blocked/" + other.getId(), ""))
                .andExpect(status().is2xxSuccessful());
        mvc.perform(authenticated(other, HttpMethod.POST, commentPath, comment)
                        .header("Idempotency-Key", commentKey))
                .andExpect(status().is4xxClientError());
    }

    private MvcResult create(User user, String path, String body, String key) throws Exception {
        return mvc.perform(authenticated(user, HttpMethod.POST, path, body).header("Idempotency-Key", key))
                .andExpect(status().isCreated()).andReturn();
    }
}
