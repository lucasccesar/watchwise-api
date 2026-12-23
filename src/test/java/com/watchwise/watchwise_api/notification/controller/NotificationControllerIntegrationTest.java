package com.watchwise.watchwise_api.notification.controller;

import com.watchwise_test.WatchwiseIntegrationTestApplication;
import com.watchwise.watchwise_api.auth.repository.RefreshTokenRepository;
import com.watchwise.watchwise_api.common.security.CookieUtil;
import com.watchwise.watchwise_api.common.security.RequestThrottler;
import com.watchwise.watchwise_api.common.security.RequestThrottlerTestSupport;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.repository.ContentRepository;
import com.watchwise.watchwise_api.follower.entity.FollowStatus;
import com.watchwise.watchwise_api.follower.entity.Follower;
import com.watchwise.watchwise_api.follower.repository.FollowerRepository;
import com.watchwise.watchwise_api.notification.entity.Notification;
import com.watchwise.watchwise_api.notification.entity.NotificationType;
import com.watchwise.watchwise_api.notification.repository.NotificationRepository;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import com.watchwise.watchwise_api.user.service.TestEmailConfirmationSender;
import com.watchwise.watchwise_api.user.service.TestRegistrationHelper;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = WatchwiseIntegrationTestApplication.class)
@AutoConfigureMockMvc
@Testcontainers
class NotificationControllerIntegrationTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.docker.compose.enabled", () -> "false");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TestEmailConfirmationSender emailConfirmationSender;

    @Autowired
    private ContentRepository contentRepository;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private FollowerRepository followerRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private RequestThrottler requestThrottler;

    private Content movie;

    @BeforeEach
    void setUp() {
        refreshTokenRepository.deleteAll();
        notificationRepository.deleteAll();
        followerRepository.deleteAll();
        contentRepository.deleteAll();
        userRepository.deleteAll();
        RequestThrottlerTestSupport.reset(requestThrottler);

        movie = contentRepository.saveAndFlush(Content.builder()
                .tmdbId("603").type(ContentType.MOVIE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
    }

    private record RegisteredUser(UUID id, Cookie accessToken, Cookie csrfToken) {
    }

    private RegisteredUser registerUser(String username) throws Exception {
        TestRegistrationHelper.RegisteredTestUser registered = TestRegistrationHelper.register(
                mockMvc, userRepository, emailConfirmationSender,
                username, username, username + "@email.com", true);
        return new RegisteredUser(registered.id(), registered.accessToken(), registered.csrfToken());
    }

    private Notification buildNotification(UUID ownerId) {
        User owner = userRepository.findById(ownerId).orElseThrow();
        return Notification.builder()
                .user(owner).type(NotificationType.RELEASE).message("The Matrix is out now")
                .content(movie).isRead(false)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build();
    }

    private Notification buildFollowedPersonNotification(UUID ownerId) {
        User owner = userRepository.findById(ownerId).orElseThrow();
        return Notification.builder()
                .user(owner).type(NotificationType.FOLLOWED_PERSON_NEW_CREDIT).message("New title from someone you follow")
                .content(movie).personTmdbId("6193").isRead(false)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build();
    }

    private Notification buildFollowNotification(UUID ownerId, UUID actorId) {
        User owner = userRepository.findById(ownerId).orElseThrow();
        User actor = userRepository.findById(actorId).orElseThrow();
        return Notification.builder()
                .user(owner)
                .latestActor(actor)
                .type(NotificationType.FOLLOW_REQUEST)
                .message(actor.getUsername() + " requested to follow you")
                .isRead(false)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
    }

    private void persistPendingFollow(UUID requesterId, UUID targetId) {
        followerRepository.saveAndFlush(Follower.builder()
                .follower(userRepository.getReferenceById(requesterId))
                .followed(userRepository.getReferenceById(targetId))
                .status(FollowStatus.PENDING)
                .createdAt(LocalDateTime.now())
                .build());
    }

    @Test
    void shouldMarkOnlyRecipientsUnreadNotificationsAndBeIdempotent() throws Exception {
        RegisteredUser owner = registerUser("readallowner");
        RegisteredUser other = registerUser("readallother");
        Notification first = notificationRepository.saveAndFlush(buildNotification(owner.id()));
        Notification second = notificationRepository.saveAndFlush(buildNotification(owner.id()));
        Notification foreign = notificationRepository.saveAndFlush(buildNotification(other.id()));
        Notification alreadyRead = buildNotification(owner.id());
        alreadyRead.setIsRead(true);
        alreadyRead.setUpdatedAt(LocalDateTime.of(2025, 1, 1, 0, 0));
        notificationRepository.saveAndFlush(alreadyRead);

        mockMvc.perform(patch("/notifications/read-all")
                        .cookie(owner.csrfToken()).header("X-XSRF-TOKEN", owner.csrfToken().getValue()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(patch("/notifications/read-all").cookie(owner.accessToken()))
                .andExpect(status().isForbidden());
        assertThat(notificationRepository.findById(first.getId()).orElseThrow().getIsRead()).isFalse();

        mockMvc.perform(patch("/notifications/read-all").cookie(owner.accessToken(), owner.csrfToken())
                        .header("X-XSRF-TOKEN", owner.csrfToken().getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(2))
                .andExpect(jsonPath("$.unreadNotifications").value(0));

        mockMvc.perform(patch("/notifications/read-all").cookie(owner.accessToken(), owner.csrfToken())
                        .header("X-XSRF-TOKEN", owner.csrfToken().getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(0))
                .andExpect(jsonPath("$.unreadNotifications").value(0));

        assertThat(notificationRepository.findAllById(List.of(first.getId(), second.getId())))
                .extracting(Notification::getIsRead).containsExactly(true, true);
        assertThat(notificationRepository.findById(foreign.getId()).orElseThrow().getIsRead()).isFalse();
        assertThat(notificationRepository.findById(alreadyRead.getId()).orElseThrow().getUpdatedAt())
                .isEqualTo(LocalDateTime.of(2025, 1, 1, 0, 0));
    }

    @Test
    void shouldContinueAfterTheLastSeenNotificationWhenNewItemsArrive() throws Exception {
        RegisteredUser owner = registerUser("cursorowner");
        RegisteredUser other = registerUser("cursorother");
        LocalDateTime time = LocalDateTime.now().minusDays(1).withNano(0);
        for (int index = 0; index < 4; index++) {
            Notification notification = buildNotification(owner.id());
            notification.setCreatedAt(time);
            notificationRepository.save(notification);
        }
        Notification read = buildNotification(owner.id());
        read.setCreatedAt(time);
        read.setIsRead(true);
        notificationRepository.saveAndFlush(read);
        notificationRepository.saveAndFlush(buildNotification(other.id()));

        var legacySecond = mockMvc.perform(get("/notifications/view").cookie(owner.accessToken())
                        .param("isRead", "false").param("size", "2").param("page", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.page").value(2)).andReturn();

        var first = mockMvc.perform(get("/notifications/view").cookie(owner.accessToken())
                        .param("isRead", "false").param("size", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nextCursor").isNotEmpty()).andReturn();
        String cursor = JsonPath.read(first.getResponse().getContentAsString(), "$.nextCursor");
        notificationRepository.saveAndFlush(buildNotification(owner.id()));

        var next = mockMvc.perform(get("/notifications/view").cookie(owner.accessToken())
                        .param("isRead", "false").param("size", "2").param("cursor", cursor))
                .andExpect(status().isOk()).andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.totalElements").value(5))
                .andExpect(jsonPath("$.totalNotifications").value(6))
                .andExpect(jsonPath("$.unreadNotifications").value(5))
                .andExpect(jsonPath("$.hasNext").value(false))
                .andExpect(jsonPath("$.nextCursor").value(org.hamcrest.Matchers.nullValue()))
                .andReturn();
        List<String> expectedIds = JsonPath.read(legacySecond.getResponse().getContentAsString(), "$.content[*].id");
        List<String> actualIds = JsonPath.read(next.getResponse().getContentAsString(), "$.content[*].id");
        assertThat(actualIds).containsExactlyElementsOf(expectedIds).hasSize(2);

        mockMvc.perform(get("/notifications/view").cookie(other.accessToken())
                        .param("isRead", "false").param("cursor", cursor))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/notifications/view").cookie(owner.accessToken())
                        .param("isRead", "true").param("cursor", cursor))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/notifications/view").cookie(owner.accessToken()).param("cursor", "%%%"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value(400));
    }

    @Test
    @DisplayName("[getNotificationsView] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForView() throws Exception {
        mockMvc.perform(get("/notifications/view"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[getNotificationsView] Should Isolate Recipient And Keep Global Counts - When Read Filter Is Applied")
    void shouldIsolateRecipientAndKeepGlobalCountsWhenReadFilterIsApplied() throws Exception {
        RegisteredUser owner = registerUser("viewowner");
        RegisteredUser otherOwner = registerUser("viewotherowner");
        RegisteredUser actor = registerUser("viewactor");

        notificationRepository.saveAndFlush(buildFollowNotification(owner.id(), actor.id()));
        Notification readNotification = buildFollowNotification(owner.id(), actor.id());
        readNotification.setIsRead(true);
        notificationRepository.saveAndFlush(readNotification);
        notificationRepository.saveAndFlush(buildFollowNotification(otherOwner.id(), actor.id()));

        mockMvc.perform(get("/notifications/view")
                        .param("isRead", "false")
                        .cookie(owner.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].latestActor.id").value(actor.id().toString()))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.totalNotifications").value(2))
                .andExpect(jsonPath("$.unreadNotifications").value(1))
                .andExpect(jsonPath("$.backdropPath").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(20));
    }

    @Test
    @DisplayName("[getNotificationsView] Should Clamp Size And Preserve Page Convention - When Requested Size Exceeds Cap")
    void shouldClampSizeAndPreservePageConventionWhenRequestedSizeExceedsCap() throws Exception {
        RegisteredUser owner = registerUser("viewpagesowner");
        RegisteredUser actor = registerUser("viewpagesactor");
        for (int index = 0; index < 21; index++) {
            Notification notification = buildFollowNotification(owner.id(), actor.id());
            notification.setCreatedAt(LocalDateTime.now().minusSeconds(index));
            notification.setUpdatedAt(notification.getCreatedAt());
            notificationRepository.save(notification);
        }
        notificationRepository.flush();

        mockMvc.perform(get("/notifications/view")
                        .param("page", "0")
                        .param("size", "100")
                        .cookie(owner.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.content.length()").value(20))
                .andExpect(jsonPath("$.totalElements").value(21))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.hasNext").value(true));

        mockMvc.perform(get("/notifications/view")
                        .param("page", "1")
                        .param("size", "100")
                        .cookie(owner.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.content.length()").value(20));

        mockMvc.perform(get("/notifications/view")
                        .param("page", "2")
                        .param("size", "100")
                        .cookie(owner.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    @DisplayName("[getNotificationsView] Should Return Empty Page And Global Counts - When Requested Page Is Beyond Results")
    void shouldReturnEmptyPageAndGlobalCountsWhenRequestedPageIsBeyondResults() throws Exception {
        RegisteredUser owner = registerUser("viewemptyowner");
        RegisteredUser actor = registerUser("viewemptyactor");
        notificationRepository.saveAndFlush(buildFollowNotification(owner.id(), actor.id()));

        mockMvc.perform(get("/notifications/view")
                        .param("page", "2")
                        .param("size", "20")
                        .cookie(owner.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0))
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.hasNext").value(false))
                .andExpect(jsonPath("$.totalNotifications").value(1))
                .andExpect(jsonPath("$.unreadNotifications").value(1));
    }

    @Test
    @DisplayName("[getNotificationsView] Should Return ApiError - When Pagination Or Boolean Binding Is Invalid")
    void shouldReturnApiErrorWhenPaginationOrBooleanBindingIsInvalid() throws Exception {
        RegisteredUser owner = registerUser("viewinvalidowner");

        mockMvc.perform(get("/notifications/view")
                        .param("page", "-1")
                        .cookie(owner.accessToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.detail").doesNotExist())
                .andExpect(jsonPath("$.title").doesNotExist());

        mockMvc.perform(get("/notifications/view")
                        .param("isRead", "not-a-boolean")
                        .cookie(owner.accessToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.detail").doesNotExist())
                .andExpect(jsonPath("$.title").doesNotExist());
    }

    @Test
    @DisplayName("[acceptFollowRequest] Should Accept Request Using latestActor Id From Visual Notification - When Follow Request Exists")
    void shouldAcceptRequestUsingLatestActorIdFromVisualNotificationWhenFollowRequestExists() throws Exception {
        RegisteredUser target = registerUser("viewaccepttarget");
        RegisteredUser requester = registerUser("viewacceptrequester");
        persistPendingFollow(requester.id(), target.id());
        Notification request = notificationRepository.saveAndFlush(buildFollowNotification(target.id(), requester.id()));

        MvcResult view = mockMvc.perform(get("/notifications/view").cookie(target.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].latestActor.id").value(requester.id().toString()))
                .andReturn();
        String requesterIdFromView = JsonPath.read(view.getResponse().getContentAsString(),
                "$.content[0].latestActor.id");

        mockMvc.perform(post("/users/me/follow-requests/{requesterId}/accept", requesterIdFromView)
                        .cookie(target.accessToken(), target.csrfToken())
                        .header("X-XSRF-TOKEN", target.csrfToken().getValue()))
                .andExpect(status().isNoContent());

        assertThat(followerRepository.findByFollowerIdAndFollowedId(requester.id(), target.id()).orElseThrow()
                .getStatus()).isEqualTo(FollowStatus.ACCEPTED);
        assertThat(notificationRepository.findById(request.getId()).orElseThrow().getIsRead()).isTrue();
    }

    @Test
    @DisplayName("[rejectFollowRequest] Should Reject Request Using latestActor Id From Visual Notification - When Follow Request Exists")
    void shouldRejectRequestUsingLatestActorIdFromVisualNotificationWhenFollowRequestExists() throws Exception {
        RegisteredUser target = registerUser("viewrejecttarget");
        RegisteredUser requester = registerUser("viewrejectrequester");
        persistPendingFollow(requester.id(), target.id());
        Notification request = notificationRepository.saveAndFlush(buildFollowNotification(target.id(), requester.id()));

        MvcResult view = mockMvc.perform(get("/notifications/view").cookie(target.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].latestActor.id").value(requester.id().toString()))
                .andReturn();
        String requesterIdFromView = JsonPath.read(view.getResponse().getContentAsString(),
                "$.content[0].latestActor.id");

        mockMvc.perform(delete("/users/me/follow-requests/{requesterId}", requesterIdFromView)
                        .cookie(target.accessToken(), target.csrfToken())
                        .header("X-XSRF-TOKEN", target.csrfToken().getValue()))
                .andExpect(status().isNoContent());

        assertThat(followerRepository.findByFollowerIdAndFollowedId(requester.id(), target.id())).isEmpty();
        assertThat(notificationRepository.findById(request.getId()).orElseThrow().getIsRead()).isTrue();
    }

    @Test
    @DisplayName("[getNotifications] Should Return The Actor Preview - When Notification Is A Follow Event")
    void shouldReturnTheActorPreviewWhenNotificationIsAFollowEvent() throws Exception {
        RegisteredUser owner = registerUser("follownotifowner");
        RegisteredUser actor = registerUser("follownotifactor");
        notificationRepository.saveAndFlush(buildFollowNotification(owner.id(), actor.id()));

        mockMvc.perform(get("/notifications").cookie(owner.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].type").value("FOLLOW_REQUEST"))
                .andExpect(jsonPath("$.content[0].latestActor.id").value(actor.id().toString()))
                .andExpect(jsonPath("$.content[0].latestActor.username").value("follownotifactor"))
                .andExpect(jsonPath("$.content[0].content").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.content[0].targetType").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.content[0].targetId").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.content[0].interactionCount").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    @DisplayName("[getNotifications] Should Return Only The Caller's Notifications - When Authenticated")
    void shouldReturnOnlyTheCallersNotificationsWhenAuthenticated() throws Exception {
        RegisteredUser lucas = registerUser("notifok");
        RegisteredUser marina = registerUser("notifother");
        Notification releaseNotification = buildNotification(lucas.id());
        releaseNotification.setCreatedAt(LocalDateTime.now().minusMinutes(1));
        notificationRepository.saveAndFlush(releaseNotification);
        notificationRepository.saveAndFlush(buildFollowedPersonNotification(lucas.id()));
        notificationRepository.saveAndFlush(buildNotification(marina.id()));

        mockMvc.perform(get("/notifications").cookie(lucas.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].type").value("FOLLOWED_PERSON_NEW_CREDIT"))
                .andExpect(jsonPath("$.content[0].message").value("New title from someone you follow"))
                .andExpect(jsonPath("$.content[0].isRead").value(false))
                .andExpect(jsonPath("$.content[0].content.tmdbId").value("603"))
                .andExpect(jsonPath("$.content[0].personTmdbId").value("6193"))
                .andExpect(jsonPath("$.content[0].latestActor").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.content[0].targetType").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.content[0].targetId").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.content[0].interactionCount").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.content[1].type").value("RELEASE"))
                .andExpect(jsonPath("$.content[1].message").value("The Matrix is out now"))
                .andExpect(jsonPath("$.content[1].isRead").value(false))
                .andExpect(jsonPath("$.content[1].content.tmdbId").value("603"))
                .andExpect(jsonPath("$.content[1].personTmdbId").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.content[1].latestActor").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.content[1].targetType").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.content[1].targetId").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.content[1].interactionCount").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    @DisplayName("[getNotifications] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresent() throws Exception {
        mockMvc.perform(get("/notifications"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[getNotifications] Should Return BadRequest - When Page Is Negative")
    void shouldReturnBadRequestWhenPageIsNegative() throws Exception {
        RegisteredUser lucas = registerUser("notifbadpage");

        mockMvc.perform(get("/notifications").param("page", "-1").cookie(lucas.accessToken()))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("[markAsRead] Should Return NoContent And Persist isRead True - When Notification Belongs To The Caller")
    void shouldReturnNoContentAndPersistIsReadTrueWhenNotificationBelongsToTheCaller() throws Exception {
        RegisteredUser lucas = registerUser("notifreadok");
        Notification notification = notificationRepository.saveAndFlush(buildNotification(lucas.id()));

        mockMvc.perform(patch("/notifications/{id}/read", notification.getId())
                        .cookie(lucas.accessToken(), lucas.csrfToken())
                        .header("X-XSRF-TOKEN", lucas.csrfToken().getValue()))
                .andExpect(status().isNoContent());

        assertThat(notificationRepository.findById(notification.getId()).orElseThrow().getIsRead()).isTrue();
    }

    @Test
    @DisplayName("[markAsRead] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForMarkAsRead() throws Exception {
        RegisteredUser lucas = registerUser("notifreadnoauth");
        Notification notification = notificationRepository.saveAndFlush(buildNotification(lucas.id()));

        mockMvc.perform(patch("/notifications/{id}/read", notification.getId())
                        .cookie(lucas.csrfToken())
                        .header("X-XSRF-TOKEN", lucas.csrfToken().getValue()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[markAsRead] Should Return Forbidden - When Csrf Token Is Missing")
    void shouldReturnForbiddenWhenCsrfTokenIsMissing() throws Exception {
        RegisteredUser lucas = registerUser("notifreadnocsrf");
        Notification notification = notificationRepository.saveAndFlush(buildNotification(lucas.id()));

        mockMvc.perform(patch("/notifications/{id}/read", notification.getId())
                        .cookie(lucas.accessToken()))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("[markAsRead] Should Return NotFound - When Notification Does Not Exist")
    void shouldReturnNotFoundWhenNotificationDoesNotExist() throws Exception {
        RegisteredUser lucas = registerUser("notifreadnotfound");

        mockMvc.perform(patch("/notifications/{id}/read", UUID.randomUUID())
                        .cookie(lucas.accessToken(), lucas.csrfToken())
                        .header("X-XSRF-TOKEN", lucas.csrfToken().getValue()))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("[markAsRead] Should Return Forbidden - When Notification Belongs To A Different User")
    void shouldReturnForbiddenWhenNotificationBelongsToADifferentUser() throws Exception {
        RegisteredUser lucas = registerUser("notifreadowner");
        RegisteredUser marina = registerUser("notifreadintruder");
        Notification notification = notificationRepository.saveAndFlush(buildNotification(lucas.id()));

        mockMvc.perform(patch("/notifications/{id}/read", notification.getId())
                        .cookie(marina.accessToken(), marina.csrfToken())
                        .header("X-XSRF-TOKEN", marina.csrfToken().getValue()))
                .andExpect(status().isForbidden());

        assertThat(notificationRepository.findById(notification.getId()).orElseThrow().getIsRead()).isFalse();
    }
}
