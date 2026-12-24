package com.watchwise.watchwise_api.userlist.controller;

import com.watchwise.watchwise_api.auth.repository.RefreshTokenRepository;
import com.watchwise.watchwise_api.common.security.CookieUtil;
import com.watchwise.watchwise_api.common.security.RequestThrottler;
import com.watchwise.watchwise_api.common.security.RequestThrottlerTestSupport;
import com.watchwise.watchwise_api.common.tmdb.TmdbClient;
import com.watchwise.watchwise_api.common.tmdb.TmdbEpisodeFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbLookupResult;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbMovieScheduleDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbSeasonFullDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbTvDisplayDetails;
import com.watchwise.watchwise_api.common.tmdb.TmdbTvFullDetails;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.repository.ContentRepository;
import com.watchwise.watchwise_api.contentrating.entity.ContentRating;
import com.watchwise.watchwise_api.contentrating.repository.ContentRatingRepository;
import com.watchwise.watchwise_api.follower.entity.FollowStatus;
import com.watchwise.watchwise_api.follower.entity.Follower;
import com.watchwise.watchwise_api.follower.repository.FollowerRepository;
import com.watchwise.watchwise_api.like.entity.Like;
import com.watchwise.watchwise_api.like.repository.LikeRepository;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import com.watchwise.watchwise_api.user.service.TestEmailConfirmationSender;
import com.watchwise.watchwise_api.userlist.entity.UserList;
import com.watchwise.watchwise_api.userlist.entity.UserListItem;
import com.watchwise.watchwise_api.userlist.entity.UserListVisibility;
import com.watchwise.watchwise_api.userlist.repository.UserListItemRepository;
import com.watchwise.watchwise_api.userlist.repository.UserListRepository;
import com.watchwise.watchwise_api.userlist.dto.UserListCreationDTO;
import com.watchwise.watchwise_api.userlist.dto.UserListPatchDTO;
import com.watchwise.watchwise_api.userlist.service.UserListService;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDateTime;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = com.watchwise_test.WatchwiseIntegrationTestApplication.class)
@AutoConfigureMockMvc
@Testcontainers
class UserListControllerIntegrationTest {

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

    @MockitoSpyBean
    private UserListRepository userListRepository;

    @Autowired
    private UserListService userListService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private UserListItemRepository userListItemRepository;

    @Autowired
    private ContentRepository contentRepository;

    @Autowired
    private ContentRatingRepository contentRatingRepository;

    @Autowired
    private FollowerRepository followerRepository;

    @Autowired
    private LikeRepository likeRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private RequestThrottler requestThrottler;

    @Autowired
    private TestEmailConfirmationSender emailConfirmationSender;

    @MockitoBean
    private TmdbClient tmdbClient;

    @Test
    void pickerReturnsOnlyOwnedListFieldsWithCurrentMembership() throws Exception {
        RegisteredUser owner = registerUser("pickerowner");
        RegisteredUser other = registerUser("pickerother");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        User otherEntity = userRepository.findById(other.id()).orElseThrow();
        UserList privateList = persistList(ownerEntity, "Private", UserListVisibility.PRIVATE);
        UserList nestedList = persistList(ownerEntity, "Nested", UserListVisibility.PUBLIC);
        UserList child = persistList(otherEntity, "Other user's list", UserListVisibility.PUBLIC);
        UserListItem item = persistContentItem(privateList, "picker-series", ContentType.SERIES, 1);
        persistNestedListItem(nestedList, child, 1);
        jdbcTemplate.update("update user_lists set rank = 1 where id = ?", privateList.getId());
        jdbcTemplate.update("update user_lists set rank = 2 where id = ?", nestedList.getId());
        String contentId = item.getContent().getId().toString();

        mockMvc.perform(get("/users/me/lists/content-picker").cookie(owner.accessToken())
                        .param("contentId", contentId).param("userId", other.id().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].id").value(privateList.getId().toString()))
                .andExpect(jsonPath("$.content[0].name").value("Private"))
                .andExpect(jsonPath("$.content[0].visibility").value("PRIVATE"))
                .andExpect(jsonPath("$.content[0].itemsCount").value(1))
                .andExpect(jsonPath("$.content[0].itemScope").value("MOVIE_OR_SERIES"))
                .andExpect(jsonPath("$.content[0].containsContent").value(true))
                .andExpect(jsonPath("$.content[0].contentItemId").value(item.getId().toString()))
                .andExpect(jsonPath("$.content[0].watchedPercentage").doesNotExist())
                .andExpect(jsonPath("$.content[0].previewItems").doesNotExist())
                .andExpect(jsonPath("$.content[1].id").value(nestedList.getId().toString()))
                .andExpect(jsonPath("$.content[1].itemScope").value("LIST"))
                .andExpect(jsonPath("$.content[1].itemsCount").value(1))
                .andExpect(jsonPath("$.content[1].containsContent").value(false))
                .andExpect(jsonPath("$.content[1].contentItemId").value(nullValue()));

        mockMvc.perform(delete(
                        "/lists/{listId}/items/by-content/{contentId}", privateList.getId(), contentId)
                        .cookie(other.accessToken(), other.csrfToken())
                        .header("X-XSRF-TOKEN", other.csrfToken().getValue()))
                .andExpect(status().isForbidden());
        for (int attempt = 0; attempt < 2; attempt++) {
            mockMvc.perform(delete(
                            "/lists/{listId}/items/by-content/{contentId}", privateList.getId(), contentId)
                            .cookie(owner.accessToken(), owner.csrfToken())
                            .header("X-XSRF-TOKEN", owner.csrfToken().getValue()))
                    .andExpect(status().isNoContent());
        }
        mockMvc.perform(get("/users/me/lists/content-picker").cookie(owner.accessToken())
                        .param("contentId", contentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].itemsCount").value(0))
                .andExpect(jsonPath("$.content[0].itemScope").value(nullValue()))
                .andExpect(jsonPath("$.content[0].containsContent").value(false))
                .andExpect(jsonPath("$.content[0].contentItemId").value(nullValue()));
        verifyNoInteractions(tmdbClient);
    }

    @Test
    void pickerRequiresAuthenticationAndSeparatesEmptyPages() throws Exception {
        RegisteredUser owner = registerUser("pickerpages");
        User entity = userRepository.findById(owner.id()).orElseThrow();
        String absent = UUID.randomUUID().toString();

        mockMvc.perform(get("/users/me/lists/content-picker").param("contentId", absent))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/users/me/lists/content-picker").cookie(owner.accessToken()))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/users/me/lists/content-picker").cookie(owner.accessToken())
                        .param("contentId", absent))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.content.length()").value(0));

        for (int index = 1; index <= 11; index++) {
            UserList list = persistList(entity, "List " + index, true);
            jdbcTemplate.update("update user_lists set rank = ? where id = ?", 12 - index, list.getId());
        }
        mockMvc.perform(get("/users/me/lists/content-picker").cookie(owner.accessToken())
                        .param("contentId", absent).param("page", "1").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].name").value("List 11"))
                .andExpect(jsonPath("$.content.length()").value(10))
                .andExpect(jsonPath("$.totalElements").value(11))
                .andExpect(jsonPath("$.hasNext").value(true));
        mockMvc.perform(get("/users/me/lists/content-picker").cookie(owner.accessToken())
                        .param("contentId", absent).param("page", "2").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].name").value("List 1"))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.hasNext").value(false));
        verifyNoInteractions(tmdbClient);
    }


    @BeforeEach
    void setUp() {
        likeRepository.deleteAll();
        userListItemRepository.deleteAll();
        userListRepository.deleteAll();
        contentRatingRepository.deleteAll();
        contentRepository.deleteAll();
        followerRepository.deleteAll();
        refreshTokenRepository.deleteAll();
        userRepository.deleteAll();
        emailConfirmationSender.clear();
        RequestThrottlerTestSupport.reset(requestThrottler);

        lenient().when(tmdbClient.getMovieFullDetails(any(), any()))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbMovieFullDetails(
                        null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null)));
        lenient().when(tmdbClient.getTvFullDetails(any(), any()))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbTvFullDetails(
                        null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null)));
        lenient().when(tmdbClient.getEpisodeFullDetails(any(), any(), any(), any()))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbEpisodeFullDetails(
                        null, null, null, null, null, null, null, null, null)));
        lenient().when(tmdbClient.getSeasonFullDetails(any(), any(), any()))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbSeasonFullDetails(
                        null, null, null, null, null, null, List.of(), null, null)));
        lenient().when(tmdbClient.getCardMetadata(any(), any()))
                .thenReturn(new TmdbLookupResult.Unavailable<>());
        lenient().when(tmdbClient.getMovieScheduleDetails(any(), any()))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbMovieScheduleDetails(null, null, null, null)));
        lenient().when(tmdbClient.getTvDisplayDetails(any(), any()))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbTvDisplayDetails(null, null, null, null, null)));
        lenient().when(tmdbClient.getSeasonEpisodeDetails(any(), any(), any()))
                .thenReturn(new TmdbLookupResult.Found<>(new TmdbSeasonFullDetails(
                        null, null, null, null, null, null, List.of(), null, null)));
    }

    private record RegisteredUser(UUID id, Cookie accessToken, Cookie csrfToken) {
    }

    private RegisteredUser registerUser(String username) throws Exception {
        MvcResult result = mockMvc.perform(registerRequest(username))
                .andExpect(status().isAccepted())
                .andReturn();

        String email = username + "@email.com";
        Cookie registrationProof = result.getResponse().getCookie(CookieUtil.REGISTRATION_PROOF_COOKIE);
        assertThat(registrationProof).isNotNull();
        MvcResult confirmation = mockMvc.perform(post("/auth/confirm-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + emailConfirmationSender.tokenFor(email) + "\"}")
                        .cookie(registrationProof))
                .andExpect(status().isNoContent())
                .andReturn();

        Cookie accessTokenCookie = confirmation.getResponse().getCookie(CookieUtil.ACCESS_TOKEN_COOKIE);
        Cookie csrfCookie = confirmation.getResponse().getCookie(CookieUtil.CSRF_TOKEN_COOKIE);
        assertThat(accessTokenCookie).isNotNull();
        assertThat(csrfCookie).isNotNull();

        User user = userRepository.findByUsernameIgnoreCaseOrEmailIgnoreCase(username, username).orElseThrow();
        return new RegisteredUser(user.getId(), accessTokenCookie, csrfCookie);
    }

    private MockHttpServletRequestBuilder registerRequest(String username) {
        String body = """
                {
                    "username": "%s",
                    "name": "%s",
                    "email": "%s@email.com",
                    "password": "Password123"
                }
                """.formatted(username, username, username);

        return post("/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private void makeProfilePrivate(RegisteredUser user) throws Exception {
        mockMvc.perform(patch("/users/me")
                        .cookie(user.accessToken(), user.csrfToken())
                        .header("X-XSRF-TOKEN", user.csrfToken().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"isProfilePublic\": false }"))
                .andExpect(status().isOk());
    }

    private void persistAcceptedFollow(UUID followerId, UUID followedId) {
        User followerUser = userRepository.findById(followerId).orElseThrow();
        User followedUser = userRepository.findById(followedId).orElseThrow();
        followerRepository.save(Follower.builder()
                .follower(followerUser)
                .followed(followedUser)
                .status(FollowStatus.ACCEPTED)
                .createdAt(LocalDateTime.now())
                .build());
    }

    private MockHttpServletRequestBuilder getUserListsRequest(RegisteredUser viewer, UUID targetUserId) {
        return get("/users/" + targetUserId + "/lists").cookie(viewer.accessToken());
    }

    private MockHttpServletRequestBuilder getDiscoverListsRequest(RegisteredUser viewer) {
        return get("/lists/discover").cookie(viewer.accessToken());
    }

    private MockHttpServletRequestBuilder getUserListByIdRequest(RegisteredUser viewer, UUID listId) {
        return get("/lists/" + listId).cookie(viewer.accessToken());
    }

    private MockHttpServletRequestBuilder getUserListByIdRequest(
            RegisteredUser viewer, UUID listId, String sortBy, String sortDirection) {
        MockHttpServletRequestBuilder request = get("/lists/" + listId).cookie(viewer.accessToken());
        if (sortBy != null) {
            request = request.param("sortBy", sortBy);
        }
        if (sortDirection != null) {
            request = request.param("sortDirection", sortDirection);
        }
        return request;
    }

    private MockHttpServletRequestBuilder getLikedListsRequest(RegisteredUser viewer) {
        return get("/users/me/liked-lists").cookie(viewer.accessToken());
    }

    private Like persistLike(User user, UserList list) {
        return likeRepository.save(Like.builder()
                .user(user)
                .list(list)
                .createdAt(LocalDateTime.now())
                .build());
    }

    private MockHttpServletRequestBuilder createRequest(RegisteredUser actor, String body) {
        return post("/users/me/lists")
                .cookie(actor.accessToken(), actor.csrfToken())
                .header("X-XSRF-TOKEN", actor.csrfToken().getValue())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private MockHttpServletRequestBuilder createBulkRequest(RegisteredUser actor, String body) {
        return post("/users/me/lists/bulk")
                .cookie(actor.accessToken(), actor.csrfToken())
                .header("X-XSRF-TOKEN", actor.csrfToken().getValue())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private String bulkCreationBody(String name, String description, UserListVisibility visibility, String itemsJson) {
        String descriptionField = description == null ? "null" : "\"" + description + "\"";
        String visibilityField = visibility == null ? "null" : "\"" + visibility + "\"";
        return """
                {
                    "name": "%s",
                    "description": %s,
                    "visibility": %s,
                    "items": %s
                }
                """.formatted(name, descriptionField, visibilityField, itemsJson);
    }

    private String contentRefJson(String tmdbId, String type) {
        return """
                { "tmdbId": "%s", "type": "%s" }
                """.formatted(tmdbId, type);
    }

    private MockHttpServletRequestBuilder updateRequest(RegisteredUser actor, UUID listId, String body) {
        return patch("/lists/" + listId)
                .cookie(actor.accessToken(), actor.csrfToken())
                .header("X-XSRF-TOKEN", actor.csrfToken().getValue())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    @Test
    void shouldSaveListMetadataWithoutBuildingTheOptionalRepresentation() throws Exception {
        RegisteredUser owner = registerUser("minimal-owner");
        RegisteredUser other = registerUser("minimal-other");
        UserList list = userListRepository.saveAndFlush(UserList.builder()
                .user(userRepository.findById(owner.id()).orElseThrow()).name("Before")
                .visibility(UserListVisibility.PRIVATE).rank(1)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());

        mockMvc.perform(updateRequest(other, list.getId(), "{\"name\":\"No access\"}")
                        .header("Prefer", "return=minimal"))
                .andExpect(status().isNotFound());
        mockMvc.perform(updateRequest(owner, list.getId(), "{\"name\":\" \"}")
                        .header("Prefer", "return=minimal"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(updateRequest(owner, list.getId(), "{\"name\":\"After\",\"description\":\"Saved\"}")
                        .header("Prefer", "RETURN=MINIMAL"))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Preference-Applied", "return=minimal"))
                .andExpect(content().string(""));
        mockMvc.perform(updateRequest(owner, list.getId(), "{\"description\":\"Representation wins\"}")
                        .header("Prefer", "return=representation, return=minimal"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("Representation wins"));
        mockMvc.perform(updateRequest(owner, list.getId(), "{\"description\":\"Multi header minimal\"}")
                        .header("Prefer", "respond-async", "return=minimal; handled=strict"))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Preference-Applied", "return=minimal"));
        mockMvc.perform(updateRequest(owner, list.getId(), "{\"description\":\"Legacy body\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("After"))
                .andExpect(jsonPath("$.description").value("Legacy body"))
                .andExpect(jsonPath("$.visibility").value("PRIVATE"))
                .andExpect(jsonPath("$.rank").value(1));
    }

    private MockHttpServletRequestBuilder deleteRequest(RegisteredUser actor, UUID listId) {
        return delete("/lists/" + listId)
                .cookie(actor.accessToken(), actor.csrfToken())
                .header("X-XSRF-TOKEN", actor.csrfToken().getValue());
    }

    private String creationBody(String name, String description, UserListVisibility visibility) {
        String descriptionField = description == null ? "null" : "\"" + description + "\"";
        String visibilityField = visibility == null ? "null" : "\"" + visibility + "\"";
        return """
                {
                    "name": "%s",
                    "description": %s,
                    "visibility": %s
                }
                """.formatted(name, descriptionField, visibilityField);
    }

    private String patchBody(String name, String description, UserListVisibility visibility) {
        String nameField = name == null ? "null" : "\"" + name + "\"";
        String descriptionField = description == null ? "null" : "\"" + description + "\"";
        String visibilityField = visibility == null ? "null" : "\"" + visibility + "\"";
        return """
                {
                    "name": %s,
                    "description": %s,
                    "visibility": %s
                }
                """.formatted(nameField, descriptionField, visibilityField);
    }

    private UserList persistList(User user, String name, boolean isPublic) {
        return persistList(user, name, isPublic ? UserListVisibility.PUBLIC : UserListVisibility.PRIVATE);
    }

    private UserList persistList(User user, String name, UserListVisibility visibility) {
        LocalDateTime now = LocalDateTime.now();
        return userListRepository.save(UserList.builder()
                .user(user)
                .name(name)
                .visibility(visibility)
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    private UserListItem persistContentItem(UserList list, String tmdbId, int position) {
        return persistContentItem(list, tmdbId, ContentType.MOVIE, position, null, null);
    }

    private UserListItem persistContentItem(UserList list, String tmdbId, ContentType type, int position) {
        return persistContentItem(list, tmdbId, type, position, null, null);
    }

    private UserListItem persistContentItem(
            UserList list, String tmdbId, ContentType type, int position, Integer runtimeMinutes, Integer totalRuntimeMinutes) {
        LocalDateTime now = LocalDateTime.now();
        Content content = contentRepository.save(Content.builder()
                .tmdbId(tmdbId)
                .type(type)
                .runtimeMinutes(runtimeMinutes)
                .totalRuntimeMinutes(totalRuntimeMinutes)
                .createdAt(now)
                .updatedAt(now)
                .build());
        return userListItemRepository.save(UserListItem.builder()
                .userList(list)
                .content(content)
                .position(position)
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    private UserListItem persistEpisodeItem(
            UserList list, String seriesTmdbId, int seasonNumber, int episodeNumber, int position) {
        LocalDateTime now = LocalDateTime.now();
        Content content = contentRepository.save(Content.builder()
                .type(ContentType.EPISODE)
                .seriesTmdbId(seriesTmdbId)
                .seasonNumber(seasonNumber)
                .episodeNumber(episodeNumber)
                .createdAt(now)
                .updatedAt(now)
                .build());
        return userListItemRepository.save(UserListItem.builder()
                .userList(list)
                .content(content)
                .position(position)
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    private UserListItem persistSeasonItem(UserList list, String seriesTmdbId, int seasonNumber, int position) {
        LocalDateTime now = LocalDateTime.now();
        Content content = contentRepository.save(Content.builder()
                .type(ContentType.SEASON)
                .seriesTmdbId(seriesTmdbId)
                .seasonNumber(seasonNumber)
                .createdAt(now)
                .updatedAt(now)
                .build());
        return userListItemRepository.save(UserListItem.builder()
                .userList(list)
                .content(content)
                .position(position)
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    private void persistCurrentRating(RegisteredUser user, Content content, int score) {
        Instant now = Instant.now();
        contentRatingRepository.save(ContentRating.builder()
                .userId(user.id())
                .contentId(content.getId())
                .contentType(content.getType())
                .score(score)
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    private void logEpisode(RegisteredUser actor, String seriesTmdbId, int seasonNumber, int episodeNumber, int score) throws Exception {
        mockMvc.perform(post("/diary")
                        .cookie(actor.accessToken(), actor.csrfToken())
                        .header("X-XSRF-TOKEN", actor.csrfToken().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "content": { "type": "EPISODE", "seriesTmdbId": "%s", "seasonNumber": %d, "episodeNumber": %d },
                                    "score": %d
                                }
                                """.formatted(seriesTmdbId, seasonNumber, episodeNumber, score)))
                .andExpect(status().isCreated());
    }

    private void logContent(RegisteredUser actor, String tmdbId, ContentType type, int score) throws Exception {
        mockMvc.perform(post("/diary")
                        .cookie(actor.accessToken(), actor.csrfToken())
                        .header("X-XSRF-TOKEN", actor.csrfToken().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                    "content": { "tmdbId": "%s", "type": "%s" },
                                    "score": %d
                                }
                                """.formatted(tmdbId, type.name(), score)))
                .andExpect(status().isCreated());
    }

    private UserListItem persistNestedListItem(UserList list, UserList childList, int position) {
        LocalDateTime now = LocalDateTime.now();
        return userListItemRepository.save(UserListItem.builder()
                .userList(list)
                .childList(childList)
                .position(position)
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    // ---------- GET /users/{userId}/lists ----------

    @Test
    @DisplayName("[getUserLists] Should Return All Lists Including Private - When Viewer Is The Owner")
    void shouldReturnAllListsIncludingPrivateWhenViewerIsTheOwner() throws Exception {
        RegisteredUser user = registerUser("getlistsowner");
        User entity = userRepository.findById(user.id()).orElseThrow();
        persistList(entity, "Public list", true);
        persistList(entity, "Private list", false);

        mockMvc.perform(getUserListsRequest(user, user.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.totalElements").value(2));
    }

    @Test
    @DisplayName("[getUserLists] Should Return Only Public Lists - When Viewer Does Not Follow Target")
    void shouldReturnOnlyPublicListsWhenViewerDoesNotFollowTarget() throws Exception {
        RegisteredUser viewer = registerUser("getlistsviewer");
        RegisteredUser target = registerUser("getliststarget");
        User targetEntity = userRepository.findById(target.id()).orElseThrow();
        persistList(targetEntity, "Public list", UserListVisibility.PUBLIC);
        persistList(targetEntity, "Followers-only list", UserListVisibility.FOLLOWERS);
        persistList(targetEntity, "Private list", UserListVisibility.PRIVATE);

        mockMvc.perform(getUserListsRequest(viewer, target.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].name").value("Public list"))
                .andExpect(jsonPath("$.content[0].user").doesNotExist());
    }

    @Test
    @DisplayName("[getUserLists] Should Return Public And Followers-Only Lists - When Viewer Follows Target")
    void shouldReturnPublicAndFollowersOnlyListsWhenViewerFollowsTarget() throws Exception {
        RegisteredUser viewer = registerUser("getlistsfollower");
        RegisteredUser target = registerUser("getlistsfollowed");
        User targetEntity = userRepository.findById(target.id()).orElseThrow();
        persistList(targetEntity, "Public list", UserListVisibility.PUBLIC);
        persistList(targetEntity, "Followers-only list", UserListVisibility.FOLLOWERS);
        persistList(targetEntity, "Private list", UserListVisibility.PRIVATE);
        persistAcceptedFollow(viewer.id(), target.id());

        mockMvc.perform(getUserListsRequest(viewer, target.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[*].name")
                        .value(org.hamcrest.Matchers.containsInAnyOrder("Public list", "Followers-only list")));
    }

    @Test
    @DisplayName("[getUserLists] Should Return Forbidden - When Target Profile Is Private And Viewer Does Not Follow")
    void shouldReturnForbiddenWhenTargetProfileIsPrivateAndViewerDoesNotFollow() throws Exception {
        RegisteredUser viewer = registerUser("getlistsprivateviewer");
        RegisteredUser target = registerUser("getlistsprivatetarget");
        makeProfilePrivate(target);

        mockMvc.perform(getUserListsRequest(viewer, target.id()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("This user profile is private"));
    }

    @Test
    @DisplayName("[getUserLists] Should Return Ok - When Target Profile Is Private But Viewer Follows Target")
    void shouldReturnOkWhenTargetProfileIsPrivateButViewerFollowsTarget() throws Exception {
        RegisteredUser viewer = registerUser("getlistsprivatefollower");
        RegisteredUser target = registerUser("getlistsprivatefollowed");
        persistAcceptedFollow(viewer.id(), target.id());
        makeProfilePrivate(target);

        mockMvc.perform(getUserListsRequest(viewer, target.id()))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("[getUserLists] Should Return Empty Content - When User Has No Lists")
    void shouldReturnEmptyContentWhenUserHasNoLists() throws Exception {
        RegisteredUser user = registerUser("getlistsempty");

        mockMvc.perform(getUserListsRequest(user, user.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0));
    }

    @Test
    @DisplayName("[getUserLists] Should Return NotFound - When Target User Does Not Exist")
    void shouldReturnNotFoundWhenTargetUserDoesNotExist() throws Exception {
        RegisteredUser viewer = registerUser("getlistsnotfound");

        mockMvc.perform(getUserListsRequest(viewer, UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("User not found"));
    }

    @Test
    @DisplayName("[getUserLists] Should Include Up To 5 Content Items Ordered By Position - When List Has More Than 5")
    void shouldIncludeUpToFiveContentItemsOrderedByPositionWhenListHasMoreThanFive() throws Exception {
        RegisteredUser user = registerUser("getlistspreview");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "My list", true);
        for (int i = 1; i <= 6; i++) {
            persistContentItem(list, "tmdb-" + i, i);
        }

        mockMvc.perform(getUserListsRequest(user, user.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].previewItems.length()").value(5))
                .andExpect(jsonPath("$.content[0].previewItems[0].tmdbId").value("tmdb-1"))
                .andExpect(jsonPath("$.content[0].previewItems[4].tmdbId").value("tmdb-5"))
                .andExpect(jsonPath("$.content[0].nestedListsCount").value(0));
    }

    @Test
    @DisplayName("[getUserLists] Should Return Empty Preview And Nested Lists Count - When List Has No Items")
    void shouldReturnEmptyPreviewAndNestedListsCountWhenListHasNoItems() throws Exception {
        RegisteredUser user = registerUser("getlistspreviewempty");
        User entity = userRepository.findById(user.id()).orElseThrow();
        persistList(entity, "My list", true);

        mockMvc.perform(getUserListsRequest(user, user.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].previewItems.length()").value(0))
                .andExpect(jsonPath("$.content[0].nestedListsCount").value(0));
    }

    @Test
    @DisplayName("[getUserLists] Should Return Empty Preview And Nested Lists Count - When List Only Has Nested Lists")
    void shouldReturnEmptyPreviewAndNestedListsCountWhenListOnlyHasNestedLists() throws Exception {
        RegisteredUser user = registerUser("getlistspreviewnested");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList listOfLists = persistList(entity, "List of lists", true);

        RegisteredUser childOwner = registerUser("getlistspreviewnestedchild");
        User childOwnerEntity = userRepository.findById(childOwner.id()).orElseThrow();
        UserList childA = persistList(childOwnerEntity, "Nested list A", true);
        UserList childB = persistList(childOwnerEntity, "Nested list B", true);
        persistNestedListItem(listOfLists, childA, 1);
        persistNestedListItem(listOfLists, childB, 2);

        mockMvc.perform(getUserListsRequest(user, user.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].previewItems.length()").value(0))
                .andExpect(jsonPath("$.content[0].nestedListsCount").value(2));
    }

    @Test
    @DisplayName("[getUserLists] Should Return Zero Watched Percentage - When No List Items Were Logged")
    void shouldReturnZeroWatchedPercentageWhenNoListItemsWereLogged() throws Exception {
        RegisteredUser user = registerUser("getlistswatchedzero");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "My list", true);
        persistContentItem(list, "550", 1);
        persistContentItem(list, "680", 2);

        mockMvc.perform(getUserListsRequest(user, user.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].watchedPercentage").value(0.0));
    }

    @Test
    @DisplayName("[getUserLists] Should Reflect Logged Content In Watched Percentage - When A List Item Is Logged Via DiaryEntry")
    void shouldReflectLoggedContentInWatchedPercentageWhenAListItemIsLoggedViaDiaryEntry() throws Exception {
        RegisteredUser user = registerUser("getlistswatchedsome");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "My list", true);
        persistContentItem(list, "550", 1);
        persistContentItem(list, "680", 2);

        mockMvc.perform(post("/diary")
                        .cookie(user.accessToken(), user.csrfToken())
                        .header("X-XSRF-TOKEN", user.csrfToken().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"content\": { \"tmdbId\": \"550\", \"type\": \"MOVIE\" } }"))
                .andExpect(status().isCreated());

        mockMvc.perform(getUserListsRequest(user, user.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].watchedPercentage").value(50.0));
    }

    @Test
    @DisplayName("[getUserLists] Should Not Double Count A Rewatch In Watched Percentage")
    void shouldNotDoubleCountARewatchInWatchedPercentage() throws Exception {
        RegisteredUser user = registerUser("getlistswatchedrewatch");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "My list", true);
        persistContentItem(list, "550", 1);

        String body = "{ \"content\": { \"tmdbId\": \"550\", \"type\": \"MOVIE\" }, \"isRewatch\": %s }";
        mockMvc.perform(post("/diary")
                        .cookie(user.accessToken(), user.csrfToken())
                        .header("X-XSRF-TOKEN", user.csrfToken().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted("null")))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/diary")
                        .cookie(user.accessToken(), user.csrfToken())
                        .header("X-XSRF-TOKEN", user.csrfToken().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.formatted("true")))
                .andExpect(status().isCreated());

        mockMvc.perform(getUserListsRequest(user, user.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].watchedPercentage").value(100.0));
    }

    @Test
    @DisplayName("[getUserLists] Should Paginate Results - When Page And Size Are Provided")
    void shouldPaginateResultsWhenPageAndSizeAreProvided() throws Exception {
        RegisteredUser user = registerUser("getlistspage");
        User entity = userRepository.findById(user.id()).orElseThrow();
        for (int index = 1; index <= 11; index++) {
            persistList(entity, "List " + index, true);
        }

        mockMvc.perform(getUserListsRequest(user, user.id()).param("page", "1").param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(10))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.hasNext").value(true));
    }

    @Test
    @DisplayName("[getUserLists] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForGet() throws Exception {
        RegisteredUser user = registerUser("getlistsnoauth");

        mockMvc.perform(get("/users/" + user.id() + "/lists"))
                .andExpect(status().isUnauthorized());
    }

    // ---------- GET /lists/discover ----------

    @Test
    @DisplayName("[getDiscoverLists] Should Return Only Public Lists Ordered By Likes - When Viewer Is Authenticated")
    void shouldReturnOnlyPublicListsOrderedByLikesWhenViewerIsAuthenticated() throws Exception {
        RegisteredUser viewer = registerUser("discovervisibilityviewer");
        RegisteredUser owner = registerUser("discovervisibilityowner");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();

        UserList publicTen = persistList(ownerEntity, "Public ten", UserListVisibility.PUBLIC);
        publicTen.setLikesCount(10);
        userListRepository.save(publicTen);
        UserList publicThree = persistList(ownerEntity, "Public three", UserListVisibility.PUBLIC);
        publicThree.setLikesCount(3);
        userListRepository.save(publicThree);
        UserList privateHundred = persistList(ownerEntity, "Private hundred", UserListVisibility.PRIVATE);
        privateHundred.setLikesCount(100);
        userListRepository.save(privateHundred);
        UserList followersFifty = persistList(ownerEntity, "Followers fifty", UserListVisibility.FOLLOWERS);
        followersFifty.setLikesCount(50);
        userListRepository.save(followersFifty);

        mockMvc.perform(getDiscoverListsRequest(viewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].name").value("Public ten"))
                .andExpect(jsonPath("$.content[0].likesCount").value(10))
                .andExpect(jsonPath("$.content[1].name").value("Public three"))
                .andExpect(jsonPath("$.content[1].likesCount").value(3));
    }

    @Test
    @DisplayName("[getDiscoverLists] Should Cap Results At Ten - When Size Exceeds The Server Limit")
    void shouldCapResultsAtTenWhenSizeExceedsTheServerLimit() throws Exception {
        RegisteredUser viewer = registerUser("discovercapviewer");
        RegisteredUser owner = registerUser("discovercapowner");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();

        for (int index = 1; index <= 11; index++) {
            UserList list = persistList(ownerEntity, "Discover list " + index, UserListVisibility.PUBLIC);
            list.setLikesCount(index);
            userListRepository.save(list);
        }

        mockMvc.perform(getDiscoverListsRequest(viewer).param("page", "1").param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(10))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.hasNext").value(true));
    }

    @Test
    @DisplayName("[getDiscoverLists] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForDiscoverLists() throws Exception {
        mockMvc.perform(get("/lists/discover"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[getDiscoverLists] Should Return An ApiError - When Size Is Below The Server Limit")
    void shouldReturnAnApiErrorWhenSizeIsBelowTheServerLimit() throws Exception {
        RegisteredUser viewer = registerUser("discoverbadsize");

        mockMvc.perform(getDiscoverListsRequest(viewer).param("size", "9"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message").value("Page size must be greater than or equal to 10"))
                .andExpect(jsonPath("$.path").value("/lists/discover"))
                .andExpect(jsonPath("$.detail").doesNotExist());
    }

    // ---------- GET /users/me/liked-lists ----------

    @Test
    @DisplayName("[getLikedLists] Should Return Only The Lists The Viewer Liked - When Called")
    void shouldReturnOnlyTheListsTheViewerLikedWhenCalled() throws Exception {
        RegisteredUser viewer = registerUser("likedlistsviewer");
        RegisteredUser owner = registerUser("likedlistsowner");
        User viewerEntity = userRepository.findById(viewer.id()).orElseThrow();
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        UserList likedList = persistList(ownerEntity, "Liked list", true);
        persistList(ownerEntity, "Not liked list", true);
        persistLike(viewerEntity, likedList);

        mockMvc.perform(getLikedListsRequest(viewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].name").value("Liked list"));
    }

    @Test
    @DisplayName("[getLikedLists] Should Return Empty Content - When The Viewer Has Liked No List")
    void shouldReturnEmptyContentWhenTheViewerHasLikedNoList() throws Exception {
        RegisteredUser viewer = registerUser("likedlistsempty");

        mockMvc.perform(getLikedListsRequest(viewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0));
    }

    @Test
    @DisplayName("[getLikedLists] Should Return Lists Most Recently Liked First - When The Viewer Liked Multiple Lists")
    void shouldReturnListsMostRecentlyLikedFirstWhenTheViewerLikedMultipleLists() throws Exception {
        RegisteredUser viewer = registerUser("likedlistsorder");
        RegisteredUser owner = registerUser("likedlistsorderowner");
        User viewerEntity = userRepository.findById(viewer.id()).orElseThrow();
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        UserList olderLiked = persistList(ownerEntity, "Older liked", true);
        UserList newerLiked = persistList(ownerEntity, "Newer liked", true);
        Like olderLike = persistLike(viewerEntity, olderLiked);
        olderLike.setCreatedAt(LocalDateTime.now().minusDays(1));
        likeRepository.save(olderLike);
        persistLike(viewerEntity, newerLiked);

        mockMvc.perform(getLikedListsRequest(viewer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].name").value("Newer liked"))
                .andExpect(jsonPath("$.content[1].name").value("Older liked"));
    }

    @Test
    @DisplayName("[getLikedLists] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForLikedLists() throws Exception {
        mockMvc.perform(get("/users/me/liked-lists"))
                .andExpect(status().isUnauthorized());
    }

    // ---------- GET /lists/{listId} ----------

    @Test
    @DisplayName("[getUserListById] Should Return The List With Its Items - When Viewer Is The Owner")
    void shouldReturnTheListWithItsItemsWhenViewerIsTheOwner() throws Exception {
        RegisteredUser user = registerUser("getbyidowner");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "My list", UserListVisibility.PRIVATE);

        mockMvc.perform(getUserListByIdRequest(user, list.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("My list"))
                .andExpect(jsonPath("$.visibility").value("PRIVATE"))
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    @DisplayName("[getUserListById] Should Sort By Series Average Runtime - When Runtime Aggregate Is Persisted")
    void shouldSortBySeriesAverageRuntimeWhenRuntimeAggregateIsPersisted() throws Exception {
        RegisteredUser user = registerUser("getbyiddurationruntime");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "Runtime list", UserListVisibility.PRIVATE);

        persistContentItem(list, "999", ContentType.SERIES, 1, null, null);
        persistContentItem(list, "1399", ContentType.SERIES, 2, 48, 4_800);
        persistContentItem(list, "550", ContentType.MOVIE, 3, 120, null);
        clearInvocations(tmdbClient);

        mockMvc.perform(getUserListByIdRequest(user, list.getId(), "duration", "asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].content.tmdbId").value("999"))
                .andExpect(jsonPath("$.items[1].content.tmdbId").value("1399"))
                .andExpect(jsonPath("$.items[2].content.tmdbId").value("550"));

        verify(tmdbClient, times(1)).getTvDisplayDetails(eq("999"), any());
        verify(tmdbClient, times(1)).getTvDisplayDetails(eq("1399"), any());
        verify(tmdbClient, times(1)).getMovieScheduleDetails(eq("550"), any());
    }

    @Test
    @DisplayName("[getUserListById] Should Reflect Logged Content In Watched Percentage - When A List Item Is Logged Via DiaryEntry")
    void shouldReflectLoggedContentInWatchedPercentageWhenAListItemIsLoggedViaDiaryEntryOnGetById() throws Exception {
        RegisteredUser user = registerUser("getbyidwatched");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "My list", UserListVisibility.PUBLIC);
        persistContentItem(list, "550", 1);
        persistContentItem(list, "680", 2);

        mockMvc.perform(getUserListByIdRequest(user, list.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.watchedPercentage").value(0.0));

        mockMvc.perform(post("/diary")
                        .cookie(user.accessToken(), user.csrfToken())
                        .header("X-XSRF-TOKEN", user.csrfToken().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"content\": { \"tmdbId\": \"550\", \"type\": \"MOVIE\" } }"))
                .andExpect(status().isCreated());

        mockMvc.perform(getUserListByIdRequest(user, list.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.watchedPercentage").value(50.0));
    }

    @Test
    @DisplayName("[getUserListById] Should Populate Watched Percentage From The Viewer's Own History - When Viewer Is A Different User From The Owner")
    void shouldPopulateWatchedPercentageFromTheViewersOwnHistoryWhenViewerIsADifferentUserFromTheOwner() throws Exception {
        RegisteredUser owner = registerUser("getbyidwatchedowner");
        RegisteredUser viewer = registerUser("getbyidwatchedviewer");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        UserList list = persistList(ownerEntity, "Public list", UserListVisibility.PUBLIC);
        persistContentItem(list, "550", 1);
        persistContentItem(list, "680", 2);

        mockMvc.perform(post("/diary")
                        .cookie(owner.accessToken(), owner.csrfToken())
                        .header("X-XSRF-TOKEN", owner.csrfToken().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"content\": { \"tmdbId\": \"550\", \"type\": \"MOVIE\" } }"))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/diary")
                        .cookie(owner.accessToken(), owner.csrfToken())
                        .header("X-XSRF-TOKEN", owner.csrfToken().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"content\": { \"tmdbId\": \"680\", \"type\": \"MOVIE\" } }"))
                .andExpect(status().isCreated());

        mockMvc.perform(getUserListByIdRequest(owner, list.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.watchedPercentage").value(100.0))
                .andExpect(jsonPath("$.items[0].contentState.watchStatus").value("WATCHED"))
                .andExpect(jsonPath("$.items[1].contentState.watchStatus").value("WATCHED"));

        mockMvc.perform(getUserListByIdRequest(viewer, list.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.watchedPercentage").value(0.0))
                .andExpect(jsonPath("$.items[0].contentState.watchStatus").value("UNWATCHED"))
                .andExpect(jsonPath("$.items[1].contentState.watchStatus").value("UNWATCHED"));
    }

    @Test
    @DisplayName("[getUserListById] Should Sort By Episode Average Rating - Using Only The Owner's Ratings, Unrated Items Last")
    void shouldSortByEpisodeAverageRatingUsingOnlyTheOwnersRatingsUnratedItemsLast() throws Exception {
        RegisteredUser owner = registerUser("getbyidepisodeavgowner");
        RegisteredUser viewer = registerUser("getbyidepisodeavgviewer");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        UserList list = persistList(ownerEntity, "Public list", UserListVisibility.PUBLIC);
        persistContentItem(list, "100", ContentType.SERIES, 1);
        persistContentItem(list, "200", ContentType.SERIES, 2);
        persistContentItem(list, "300", ContentType.MOVIE, 3);

        logEpisode(owner, "100", 1, 1, 4);
        logEpisode(owner, "100", 1, 2, 6);
        logEpisode(owner, "200", 1, 1, 10);
        logEpisode(owner, "200", 1, 2, 8);
        logEpisode(viewer, "100", 1, 1, 10);
        logEpisode(viewer, "100", 1, 2, 10);

        mockMvc.perform(getUserListByIdRequest(owner, list.getId(), "episodeAvgRating", "desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].content.tmdbId").value("200"))
                .andExpect(jsonPath("$.items[1].content.tmdbId").value("100"))
                .andExpect(jsonPath("$.items[2].content.tmdbId").value("300"));

        mockMvc.perform(getUserListByIdRequest(owner, list.getId(), "episodeAvgRating", "asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].content.tmdbId").value("100"))
                .andExpect(jsonPath("$.items[1].content.tmdbId").value("200"))
                .andExpect(jsonPath("$.items[2].content.tmdbId").value("300"));
    }

    @Test
    @DisplayName("[getUserListById] Should Return Rating Averages And Sort By Global Episode Average - Using Public Profiles")
    void shouldReturnRatingAveragesAndSortByGlobalEpisodeAverageUsingPublicProfiles() throws Exception {
        RegisteredUser owner = registerUser("getbyidglobalepisodeowner");
        RegisteredUser publicRater = registerUser("getbyidglobalepisodepublic");
        RegisteredUser privateRater = registerUser("getbyidglobalepisodeprivate");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        UserList list = persistList(ownerEntity, "Public list", UserListVisibility.PUBLIC);
        Content series100 = persistContentItem(list, "100", ContentType.SERIES, 1).getContent();
        Content series200 = persistContentItem(list, "200", ContentType.SERIES, 2).getContent();
        persistContentItem(list, "300", ContentType.MOVIE, 3);
        makeProfilePrivate(privateRater);

        logEpisode(owner, "100", 1, 1, 4);
        logEpisode(owner, "100", 1, 2, 6);
        logEpisode(owner, "200", 1, 1, 10);
        logEpisode(publicRater, "100", 1, 1, 8);
        logEpisode(publicRater, "200", 1, 1, 6);
        logEpisode(privateRater, "100", 1, 1, 10);
        logEpisode(privateRater, "200", 1, 1, 2);
        persistCurrentRating(owner, series100, 4);
        persistCurrentRating(owner, series200, 6);
        persistCurrentRating(publicRater, series100, 8);
        persistCurrentRating(publicRater, series200, 10);
        persistCurrentRating(privateRater, series100, 10);
        persistCurrentRating(privateRater, series200, 1);

        mockMvc.perform(getUserListByIdRequest(owner, list.getId(), "globalEpisodeAvgRating", "asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].content.tmdbId").value("100"))
                .andExpect(jsonPath("$.items[0].episodeAverageRating").value(5.0))
                .andExpect(jsonPath("$.items[0].globalEpisodeAverageRating").value(6.0))
                .andExpect(jsonPath("$.items[0].contentAverageRating").value(6.0))
                .andExpect(jsonPath("$.items[1].content.tmdbId").value("200"))
                .andExpect(jsonPath("$.items[1].episodeAverageRating").value(10.0))
                .andExpect(jsonPath("$.items[1].globalEpisodeAverageRating").value(8.0))
                .andExpect(jsonPath("$.items[1].contentAverageRating").value(8.0))
                .andExpect(jsonPath("$.items[2].content.tmdbId").value("300"))
                .andExpect(jsonPath("$.items[2].episodeAverageRating").value(nullValue()))
                .andExpect(jsonPath("$.items[2].globalEpisodeAverageRating").value(nullValue()))
                .andExpect(jsonPath("$.items[2].contentAverageRating").value(nullValue()));
    }

    @Test
    @DisplayName("[getUserListById] Should Sort By Direct Content Average - Using Public Profiles And Nulls Last")
    void shouldSortByDirectContentAverageUsingPublicProfilesAndNullsLast() throws Exception {
        RegisteredUser owner = registerUser("getbyidcontentavgowner");
        RegisteredUser publicRater = registerUser("getbyidcontentavgpublic");
        RegisteredUser privateRater = registerUser("getbyidcontentavgprivate");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        UserList list = persistList(ownerEntity, "Public list", UserListVisibility.PUBLIC);
        persistContentItem(list, "400", ContentType.MOVIE, 1);
        persistContentItem(list, "500", ContentType.MOVIE, 2);
        persistContentItem(list, "600", ContentType.MOVIE, 3);
        makeProfilePrivate(privateRater);

        logContent(owner, "400", ContentType.MOVIE, 4);
        logContent(publicRater, "400", ContentType.MOVIE, 6);
        logContent(owner, "500", ContentType.MOVIE, 8);
        logContent(publicRater, "500", ContentType.MOVIE, 10);
        logContent(privateRater, "400", ContentType.MOVIE, 1);
        logContent(privateRater, "500", ContentType.MOVIE, 1);

        mockMvc.perform(getUserListByIdRequest(owner, list.getId(), "contentAvgRating", "asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].content.tmdbId").value("400"))
                .andExpect(jsonPath("$.items[0].episodeAverageRating").value(nullValue()))
                .andExpect(jsonPath("$.items[0].globalEpisodeAverageRating").value(nullValue()))
                .andExpect(jsonPath("$.items[0].contentAverageRating").value(5.0))
                .andExpect(jsonPath("$.items[1].content.tmdbId").value("500"))
                .andExpect(jsonPath("$.items[1].contentAverageRating").value(9.0))
                .andExpect(jsonPath("$.items[2].content.tmdbId").value("600"))
                .andExpect(jsonPath("$.items[2].contentAverageRating").value(nullValue()));
    }

    @Test
    @DisplayName("[getUserListById] Should Use Current Ratings For Series And Season Content Averages")
    void shouldUseCurrentRatingsForSeriesAndSeasonListContentAverages() throws Exception {
        RegisteredUser owner = registerUser("getbyidopinionavgowner");
        RegisteredUser publicRater = registerUser("getbyidopinionavgpublic");
        RegisteredUser privateRater = registerUser("getbyidopinionavgprivate");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        UserList list = persistList(ownerEntity, "Public list", UserListVisibility.PUBLIC);
        Content series = persistContentItem(list, "81001", ContentType.SERIES, 1).getContent();
        Content season = persistSeasonItem(list, "81001", 1, 2).getContent();
        makeProfilePrivate(privateRater);

        persistCurrentRating(owner, series, 8);
        persistCurrentRating(publicRater, series, 6);
        persistCurrentRating(privateRater, series, 10);
        persistCurrentRating(owner, season, 4);
        persistCurrentRating(publicRater, season, 8);
        persistCurrentRating(privateRater, season, 10);

        mockMvc.perform(getUserListByIdRequest(owner, list.getId(), "contentAvgRating", "desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].content.type").value("SERIES"))
                .andExpect(jsonPath("$.items[0].contentAverageRating").value(7.0))
                .andExpect(jsonPath("$.items[1].content.type").value("SEASON"))
                .andExpect(jsonPath("$.items[1].contentAverageRating").value(6.0));
    }

    @Test
    @DisplayName("[getUserListById] Should Hide Owner Episode Ratings - When Private Owner's Public List Is Read By Another User")
    void shouldHideOwnerEpisodeRatingsWhenPrivateOwnersPublicListIsReadByAnotherUser() throws Exception {
        RegisteredUser owner = registerUser("getbyidprivateepisodeowner");
        RegisteredUser viewer = registerUser("getbyidprivateepisodeviewer");
        RegisteredUser publicRater = registerUser("getbyidprivateepisodepublic");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        UserList list = persistList(ownerEntity, "Public list", UserListVisibility.PUBLIC);
        Content series = persistContentItem(list, "700", ContentType.SERIES, 1).getContent();
        makeProfilePrivate(owner);
        logEpisode(owner, "700", 1, 1, 10);
        logEpisode(publicRater, "700", 1, 1, 7);
        persistCurrentRating(owner, series, 10);
        persistCurrentRating(publicRater, series, 6);

        mockMvc.perform(getUserListByIdRequest(viewer, list.getId(), "episodeAvgRating", "desc"))
                .andExpect(status().isForbidden());

        mockMvc.perform(getUserListByIdRequest(viewer, list.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].episodeAverageRating").value(nullValue()))
                .andExpect(jsonPath("$.items[0].globalEpisodeAverageRating").value(7.0))
                .andExpect(jsonPath("$.items[0].contentAverageRating").value(6.0));
    }

    @Test
    @DisplayName("[getUserListById] Should Return BadRequest - When Item SortBy Is Unknown")
    void shouldReturnBadRequestWhenItemSortByIsUnknown() throws Exception {
        RegisteredUser user = registerUser("getbyidunknownsort");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "My list", UserListVisibility.PUBLIC);

        mockMvc.perform(getUserListByIdRequest(user, list.getId(), "unknownField", null))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("[getUserListById] Should Cap Episode Items At 24 And Preserve Metadata - When Size Exceeds The Episode Limit")
    void shouldCapEpisodeItemsAt24AndPreserveMetadataWhenSizeExceedsTheEpisodeLimit() throws Exception {
        RegisteredUser user = registerUser("getbyidepisodepagecap");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "Episode list", UserListVisibility.PUBLIC);
        for (int episodeNumber = 1; episodeNumber <= 25; episodeNumber++) {
            persistEpisodeItem(list, "series-episode-cap", 1, episodeNumber, episodeNumber);
        }

        mockMvc.perform(getUserListByIdRequest(user, list.getId()).param("page", "1").param("size", "99"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(24))
                .andExpect(jsonPath("$.itemsSize").value(24))
                .andExpect(jsonPath("$.itemsTotalElements").value(25))
                .andExpect(jsonPath("$.itemsTotalPages").value(2))
                .andExpect(jsonPath("$.itemsHasNext").value(true));
    }

    @Test
    @DisplayName("[getUserListById] Should Cap Movie Items At 30 And Preserve Metadata - When Size Exceeds The Movie Limit")
    void shouldCapMovieItemsAt30AndPreserveMetadataWhenSizeExceedsTheMovieLimit() throws Exception {
        RegisteredUser user = registerUser("getbyidmoviepagecap");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "Movie list", UserListVisibility.PUBLIC);
        for (int movieNumber = 1; movieNumber <= 31; movieNumber++) {
            persistContentItem(list, "movie-page-cap-" + movieNumber, movieNumber);
        }

        mockMvc.perform(getUserListByIdRequest(user, list.getId()).param("page", "1").param("size", "99"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(30))
                .andExpect(jsonPath("$.itemsSize").value(30))
                .andExpect(jsonPath("$.itemsTotalElements").value(31))
                .andExpect(jsonPath("$.itemsTotalPages").value(2))
                .andExpect(jsonPath("$.itemsHasNext").value(true));
    }

    @Test
    @DisplayName("[getUserListById] Should Return An Empty Page With Unchanged Metadata - When Page Is Beyond The End")
    void shouldReturnAnEmptyPageWithUnchangedMetadataWhenPageIsBeyondTheEnd() throws Exception {
        RegisteredUser user = registerUser("getbyidpagebeyondend");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "Movie list", UserListVisibility.PUBLIC);
        for (int movieNumber = 1; movieNumber <= 31; movieNumber++) {
            persistContentItem(list, "movie-page-end-" + movieNumber, movieNumber);
        }

        mockMvc.perform(getUserListByIdRequest(user, list.getId()).param("page", "3").param("size", "99"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.itemsPage").value(3))
                .andExpect(jsonPath("$.itemsSize").value(30))
                .andExpect(jsonPath("$.itemsTotalElements").value(31))
                .andExpect(jsonPath("$.itemsTotalPages").value(2))
                .andExpect(jsonPath("$.itemsHasNext").value(false));
    }

    @Test
    @DisplayName("[getUserListById] Should Return An ApiError - When Item Page Size Is Zero")
    void shouldReturnAnApiErrorWhenItemPageSizeIsZero() throws Exception {
        RegisteredUser user = registerUser("getbyidsizezero");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "Movie list", UserListVisibility.PUBLIC);

        mockMvc.perform(getUserListByIdRequest(user, list.getId()).param("size", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message").value("Page size must be greater than 0"))
                .andExpect(jsonPath("$.path").value("/lists/" + list.getId()))
                .andExpect(jsonPath("$.detail").doesNotExist());
    }

    @Test
    @DisplayName("[getUserListById] Should Return An ApiError - When Item Page Is Zero")
    void shouldReturnAnApiErrorWhenItemPageIsZero() throws Exception {
        RegisteredUser user = registerUser("getbyidpagezero");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "Movie list", UserListVisibility.PUBLIC);

        mockMvc.perform(getUserListByIdRequest(user, list.getId()).param("page", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message").value("Page number must be greater than 0"))
                .andExpect(jsonPath("$.path").value("/lists/" + list.getId()))
                .andExpect(jsonPath("$.detail").doesNotExist());
    }

    @Test
    @DisplayName("[getUserListById] Should Return The List - When List Is Public And Viewer Is A Different User")
    void shouldReturnTheListWhenListIsPublicAndViewerIsADifferentUser() throws Exception {
        RegisteredUser owner = registerUser("getbyidpublicowner");
        RegisteredUser viewer = registerUser("getbyidpublicviewer");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        UserList list = persistList(ownerEntity, "Public list", UserListVisibility.PUBLIC);

        mockMvc.perform(getUserListByIdRequest(viewer, list.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Public list"));
    }

    @Test
    @DisplayName("[getUserListById] Should Return The List - When Owner's Profile Is Private But The List Itself Is Public")
    void shouldReturnTheListWhenOwnersProfileIsPrivateButTheListItselfIsPublic() throws Exception {
        RegisteredUser owner = registerUser("getbyidprivateprofile");
        RegisteredUser viewer = registerUser("getbyidprivateprofileviewer");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        UserList list = persistList(ownerEntity, "Public list", UserListVisibility.PUBLIC);
        makeProfilePrivate(owner);

        mockMvc.perform(getUserListByIdRequest(viewer, list.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Public list"));
    }

    @Test
    @DisplayName("[getUserListById] Should Return The List - When List Is Followers-Only And Viewer Follows The Owner")
    void shouldReturnTheListWhenListIsFollowersOnlyAndViewerFollowsTheOwner() throws Exception {
        RegisteredUser owner = registerUser("getbyidfollowersowner");
        RegisteredUser viewer = registerUser("getbyidfollowersviewer");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        UserList list = persistList(ownerEntity, "Followers-only list", UserListVisibility.FOLLOWERS);
        persistAcceptedFollow(viewer.id(), owner.id());

        mockMvc.perform(getUserListByIdRequest(viewer, list.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Followers-only list"));
    }

    @Test
    @DisplayName("[getUserListById] Should Return Forbidden - When List Is Followers-Only And Viewer Does Not Follow The Owner")
    void shouldReturnForbiddenWhenListIsFollowersOnlyAndViewerDoesNotFollowTheOwner() throws Exception {
        RegisteredUser owner = registerUser("getbyidforbiddenfollowers");
        RegisteredUser viewer = registerUser("getbyidforbiddenfollowersviewer");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        UserList list = persistList(ownerEntity, "Followers-only list", UserListVisibility.FOLLOWERS);

        mockMvc.perform(getUserListByIdRequest(viewer, list.getId()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("This list is private"));
    }

    @Test
    @DisplayName("[getUserListById] Should Return Forbidden - When List Is Private And Viewer Is A Different User")
    void shouldReturnForbiddenWhenListIsPrivateAndViewerIsADifferentUser() throws Exception {
        RegisteredUser owner = registerUser("getbyidforbiddenprivate");
        RegisteredUser viewer = registerUser("getbyidforbiddenprivateviewer");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        UserList list = persistList(ownerEntity, "Private list", UserListVisibility.PRIVATE);

        mockMvc.perform(getUserListByIdRequest(viewer, list.getId()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("This list is private"));
    }

    @Test
    @DisplayName("[getUserListById] Should Return NotFound - When List Does Not Exist")
    void shouldReturnNotFoundWhenListDoesNotExistOnGetById() throws Exception {
        RegisteredUser user = registerUser("getbyidnotfound");

        mockMvc.perform(getUserListByIdRequest(user, UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("List not found"));
    }

    @Test
    @DisplayName("[getUserListProgress] Should Return Aggregated Movie Progress Without Item State - When The List Contains Movie Items")
    void shouldReturnAggregatedMovieProgressWithoutItemStateWhenTheListContainsMovieItems() throws Exception {
        RegisteredUser user = registerUser("listprogressmovie");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "Movie progress", UserListVisibility.PUBLIC);
        persistContentItem(list, "550", 1);
        clearInvocations(tmdbClient);

        mockMvc.perform(get("/lists/{listId}/progress", list.getId())
                        .cookie(user.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Movie progress"))
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.watchedItems").value(0))
                .andExpect(jsonPath("$.movieProgress.totalItems").value(1))
                .andExpect(jsonPath("$.movieProgress.watchedItems").value(0))
                .andExpect(jsonPath("$.movieProgress.remainingItems").value(1))
                .andExpect(jsonPath("$.movieProgress.totalRuntimeMinutes").value(0))
                .andExpect(jsonPath("$.movieProgress.watchedRuntimeMinutes").value(0))
                .andExpect(jsonPath("$.movieProgress.remainingRuntimeMinutes").value(0))
                .andExpect(jsonPath("$.seriesProgressAggregate.totalSeriesCount").value(0))
                .andExpect(jsonPath("$.items[0].content.tmdbId").value("550"))
                .andExpect(jsonPath("$.items[0].contentState").doesNotExist())
                .andExpect(jsonPath("$.items[0].seriesProgress").doesNotExist())
                .andExpect(jsonPath("$.items[0].seasonProgress").doesNotExist());

        mockMvc.perform(get("/lists/{listId}/progress", list.getId())
                        .param("view", "screen")
                        .cookie(user.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.movieProgress.remainingItems").value(1))
                .andExpect(jsonPath("$.items[0].content.tmdbId").value("550"))
                .andExpect(jsonPath("$.items[0].content.id").isNotEmpty())
                .andExpect(jsonPath("$.items[0].createdAt").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.items[0].content.genres").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.commentsCount").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.hasNext").doesNotHaveJsonPath());
        verifyNoInteractions(tmdbClient);
    }

    @Test
    @DisplayName("[getUserListProgress] Should Reject A Nested-List List - When Requested Over HTTP")
    void shouldRejectANestedListListWhenRequestedOverHttp() throws Exception {
        RegisteredUser user = registerUser("listprogressnested");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "Nested", UserListVisibility.PUBLIC);
        UserList childList = persistList(entity, "Child", UserListVisibility.PUBLIC);
        persistNestedListItem(list, childList, 1);

        mockMvc.perform(get("/lists/{listId}/progress", list.getId())
                        .cookie(user.accessToken()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("List progress is only available for content lists"));
    }

    @Test
    @DisplayName("[getUserListById] Should Report The Locked Content Type Group As ItemScope - When List Has A Movie Item")
    void shouldReportTheLockedContentTypeGroupAsItemScopeWhenListHasAMovieItem() throws Exception {
        RegisteredUser user = registerUser("itemscopeowner");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "My list", UserListVisibility.PUBLIC);
        persistContentItem(list, "550", 1);

        mockMvc.perform(getUserListByIdRequest(user, list.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemScope").value("MOVIE_OR_SERIES"));
    }

    @Test
    @DisplayName("[getUserListById] Should Report Null ItemScope - When List Has No Items Yet")
    void shouldReportNullItemScopeWhenListHasNoItemsYet() throws Exception {
        RegisteredUser user = registerUser("itemscopeempty");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "Empty list", UserListVisibility.PUBLIC);

        mockMvc.perform(getUserListByIdRequest(user, list.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemScope").doesNotExist());
    }

    @Test
    @DisplayName("[getUserListById] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForGetById() throws Exception {
        mockMvc.perform(get("/lists/" + UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[getUserListProgress] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForGetUserListProgress() throws Exception {
        mockMvc.perform(get("/lists/{listId}/progress", UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
    }

    // ---------- POST /users/me/lists ----------

    @Test
    @DisplayName("[createUserList] Should Return Created And Persist The List - When Payload Is Valid")
    void shouldReturnCreatedAndPersistTheListWhenPayloadIsValid() throws Exception {
        RegisteredUser user = registerUser("createlistok");

        mockMvc.perform(createRequest(user, creationBody("Best sci-fi of the 90s", "A curated list", UserListVisibility.PRIVATE)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Best sci-fi of the 90s"))
                .andExpect(jsonPath("$.description").value("A curated list"))
                .andExpect(jsonPath("$.visibility").value("PRIVATE"))
                .andExpect(jsonPath("$.user").doesNotExist());

        User entity = userRepository.findById(user.id()).orElseThrow();
        assertThat(userListRepository.findByUserId(entity.getId())).hasSize(1);
    }

    @Test
    @DisplayName("[createUserList] Should Append A Contiguous Rank - When A Middle List Was Deleted")
    void shouldAppendContiguousRankWhenMiddleListWasDeleted() throws Exception {
        RegisteredUser user = registerUser("createlistrankgap");

        mockMvc.perform(createRequest(user, creationBody("A", null, null))).andExpect(status().isCreated());
        mockMvc.perform(createRequest(user, creationBody("B", null, null))).andExpect(status().isCreated());
        mockMvc.perform(createRequest(user, creationBody("C", null, null))).andExpect(status().isCreated());
        UserList middleList = userListRepository.findByUserId(user.id()).stream()
                .filter(list -> list.getName().equals("B"))
                .findFirst()
                .orElseThrow();

        mockMvc.perform(deleteRequest(user, middleList.getId())).andExpect(status().isNoContent());

        mockMvc.perform(createRequest(user, creationBody("D", null, null)))
                .andExpect(status().isCreated());

        assertThat(userListRepository.findByUserId(user.id()))
                .extracting(UserList::getRank)
                .containsExactlyInAnyOrder(1, 2, 3);
    }

    @Test
    @DisplayName("[deleteUserList] Should Remove The Items And Compact The Ranks - When Later Ranks Have Gaps")
    void shouldRemoveTheItemsAndCompactTheRanksWhenLaterRanksHaveGaps() throws Exception {
        RegisteredUser user = registerUser("deletepopulatedlist");
        mockMvc.perform(createRequest(user, creationBody("Primeira", null, null))).andExpect(status().isCreated());
        String items = "[" + contentRefJson("5000", "MOVIE") + "," + contentRefJson("5001", "MOVIE") + "]";
        MvcResult result = mockMvc.perform(createBulkRequest(user, bulkCreationBody("Alvo", null, null, items)))
                .andExpect(status().isCreated()).andReturn();
        UUID id = UUID.fromString(com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.id"));
        mockMvc.perform(createRequest(user, creationBody("Terceira", null, null))).andExpect(status().isCreated());
        mockMvc.perform(createRequest(user, creationBody("Ultima", null, null))).andExpect(status().isCreated());
        jdbcTemplate.update("UPDATE user_lists SET rank = 7 WHERE user_id = ? AND rank = 4", user.id());
        String revisionQuery = "SELECT user_list_order_revision FROM users WHERE id = ?";
        Long previousRevision = jdbcTemplate.queryForObject(revisionQuery, Long.class, user.id());
        assertThat(userListItemRepository.findByUserListIdOrderByPositionAsc(id)).hasSize(2);

        mockMvc.perform(deleteRequest(user, id)).andExpect(status().isNoContent());

        assertThat(userListRepository.findById(id)).isEmpty();
        assertThat(userListItemRepository.findByUserListIdOrderByPositionAsc(id)).isEmpty();
        assertThat(userListRepository.findByUserId(user.id())).extracting(UserList::getRank)
                .containsExactlyInAnyOrder(1, 2, 3);
        assertThat(jdbcTemplate.queryForObject(revisionQuery, Long.class, user.id()))
                .isEqualTo(previousRevision + 3);
    }

    @Test
    @DisplayName("[createUserListWithItems] Should Append A Contiguous Rank - When A Middle List Was Deleted")
    void shouldAppendContiguousRankWhenMiddleListWasDeletedBeforeBulkCreate() throws Exception {
        RegisteredUser user = registerUser("bulkcreatelistrankgap");
        mockMvc.perform(createRequest(user, creationBody("A", null, null))).andExpect(status().isCreated());
        mockMvc.perform(createRequest(user, creationBody("B", null, null))).andExpect(status().isCreated());
        mockMvc.perform(createRequest(user, creationBody("C", null, null))).andExpect(status().isCreated());
        UserList middleList = userListRepository.findByUserId(user.id()).stream()
                .filter(list -> list.getName().equals("B"))
                .findFirst()
                .orElseThrow();

        mockMvc.perform(deleteRequest(user, middleList.getId())).andExpect(status().isNoContent());

        String items = "[" + contentRefJson("5000", "MOVIE") + "]";
        mockMvc.perform(createBulkRequest(user, bulkCreationBody("D", null, null, items)))
                .andExpect(status().isCreated());

        assertThat(userListRepository.findByUserId(user.id()).stream()
                .map(UserList::getRank)
                .sorted()
                .toList()).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("[user list rank mutations] Should Keep Ranks Contiguous - When Create, Rank, And Delete Run Concurrently")
    void shouldKeepRanksContiguousWhenCreateRankAndDeleteRunConcurrently() throws Exception {
        RegisteredUser user = registerUser("concurrentlistrankchanges");
        mockMvc.perform(createRequest(user, creationBody("A", null, null))).andExpect(status().isCreated());
        mockMvc.perform(createRequest(user, creationBody("B", null, null))).andExpect(status().isCreated());
        mockMvc.perform(createRequest(user, creationBody("C", null, null))).andExpect(status().isCreated());
        mockMvc.perform(createRequest(user, creationBody("D", null, null))).andExpect(status().isCreated());
        UserList middleList = userListRepository.findByUserId(user.id()).stream()
                .filter(list -> list.getName().equals("B"))
                .findFirst()
                .orElseThrow();
        UserList reorderedList = userListRepository.findByUserId(user.id()).stream()
                .filter(list -> list.getName().equals("D"))
                .findFirst()
                .orElseThrow();

        CountDownLatch ready = new CountDownLatch(3);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(3);
        try {
            Future<?> create = executor.submit(() -> runRankMutationAtBarrier(ready, start, () ->
                    new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                            userListService.createUserList(user.id(), new UserListCreationDTO("E", null, null)))));
            Future<?> rank = executor.submit(() -> runRankMutationAtBarrier(ready, start, () ->
                    new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                            userListService.updateUserList(user.id(), reorderedList.getId(),
                                    new UserListPatchDTO(null, null, null, 1)))));
            Future<?> delete = executor.submit(() -> runRankMutationAtBarrier(ready, start, () ->
                    new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                            userListService.deleteUserList(user.id(), middleList.getId()))));

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            create.get(20, TimeUnit.SECONDS);
            rank.get(20, TimeUnit.SECONDS);
            delete.get(20, TimeUnit.SECONDS);
        } finally {
            start.countDown();
            executor.shutdownNow();
        }

        assertThat(userListRepository.findByUserId(user.id()).stream()
                .map(UserList::getRank)
                .sorted()
                .toList()).containsExactly(1, 2, 3, 4);
    }

    @Test
    @DisplayName("[deleteUserList] Should Compact From The Current Rank - When Rank Changes After Preflight")
    void shouldCompactFromTheCurrentRankWhenRankChangesAfterDeletePreflight() throws Exception {
        RegisteredUser user = registerUser("deletecurrentrankafterpreflight");
        mockMvc.perform(createRequest(user, creationBody("A", null, null))).andExpect(status().isCreated());
        mockMvc.perform(createRequest(user, creationBody("B", null, null))).andExpect(status().isCreated());
        mockMvc.perform(createRequest(user, creationBody("C", null, null))).andExpect(status().isCreated());
        mockMvc.perform(createRequest(user, creationBody("D", null, null))).andExpect(status().isCreated());
        UserList deletedList = userListRepository.findByUserId(user.id()).stream()
                .filter(list -> list.getName().equals("B"))
                .findFirst()
                .orElseThrow();

        CountDownLatch deletePreflightLoaded = new CountDownLatch(1);
        CountDownLatch resumeDelete = new CountDownLatch(1);
        AtomicBoolean pauseDeleteOnce = new AtomicBoolean(true);
        doAnswer(invocation -> {
            Object result = java.util.Optional.ofNullable(
                    entityManager.find(UserList.class, invocation.getArgument(0)));
            if (deletedList.getId().equals(invocation.getArgument(0))
                    && pauseDeleteOnce.compareAndSet(true, false)) {
                deletePreflightLoaded.countDown();
                if (!resumeDelete.await(10, TimeUnit.SECONDS)) {
                    throw new AssertionError("Timed out waiting to resume list deletion");
                }
            }
            return result;
        }).when(userListRepository).findById(deletedList.getId());

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> deletion = executor.submit(() -> new TransactionTemplate(transactionManager)
                    .executeWithoutResult(status -> userListService.deleteUserList(user.id(), deletedList.getId())));
            assertThat(deletePreflightLoaded.await(10, TimeUnit.SECONDS)).isTrue();

            userListService.updateUserList(user.id(), deletedList.getId(),
                    new UserListPatchDTO(null, null, null, 4));

            resumeDelete.countDown();
            deletion.get(20, TimeUnit.SECONDS);
        } finally {
            resumeDelete.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(userListRepository.findByUserId(user.id()).stream()
                .map(UserList::getRank)
                .sorted()
                .toList()).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("[updateUserList] Should Preserve Compacted Rank - When Metadata Patch Overlaps Deletion")
    void shouldPreserveCompactedRankWhenMetadataPatchOverlapsDeletion() throws Exception {
        RegisteredUser user = registerUser("metadatapatchrankrace");
        mockMvc.perform(createRequest(user, creationBody("A", null, null))).andExpect(status().isCreated());
        mockMvc.perform(createRequest(user, creationBody("B", null, null))).andExpect(status().isCreated());
        mockMvc.perform(createRequest(user, creationBody("C", null, null))).andExpect(status().isCreated());
        UserList middleList = userListRepository.findByUserId(user.id()).stream()
                .filter(list -> list.getName().equals("B"))
                .findFirst()
                .orElseThrow();
        UserList lastList = userListRepository.findByUserId(user.id()).stream()
                .filter(list -> list.getName().equals("C"))
                .findFirst()
                .orElseThrow();

        CountDownLatch patchPausedBeforeFlush = new CountDownLatch(1);
        CountDownLatch resumePatch = new CountDownLatch(1);
        CountDownLatch deleteBackendKnown = new CountDownLatch(1);
        AtomicBoolean pausePatchOnce = new AtomicBoolean(true);
        AtomicInteger deleteBackendPid = new AtomicInteger();

        doAnswer(invocation -> {
            UserList list = invocation.getArgument(0);
            if (lastList.getId().equals(list.getId()) && pausePatchOnce.compareAndSet(true, false)) {
                patchPausedBeforeFlush.countDown();
                if (!resumePatch.await(20, TimeUnit.SECONDS)) {
                    throw new AssertionError("Timed out waiting to resume metadata PATCH");
                }
            }
            UserList merged = entityManager.merge(list);
            entityManager.flush();
            return merged;
        }).when(userListRepository).saveAndFlush(any(UserList.class));

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> patch = executor.submit(() -> {
                mockMvc.perform(updateRequest(user, lastList.getId(), patchBody("Renamed C", null, null)))
                        .andExpect(status().isOk());
                return null;
            });
            assertThat(patchPausedBeforeFlush.await(10, TimeUnit.SECONDS)).isTrue();

            Future<?> delete = executor.submit(() -> {
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    deleteBackendPid.set(jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    deleteBackendKnown.countDown();
                    userListService.deleteUserList(user.id(), middleList.getId());
                });
                return null;
            });
            assertThat(deleteBackendKnown.await(10, TimeUnit.SECONDS)).isTrue();
            boolean deleteWaitedForPatch = awaitBackendLockWaitOrCompletion(delete, deleteBackendPid.get());

            if (!deleteWaitedForPatch) {
                delete.get(20, TimeUnit.SECONDS);
            }
            resumePatch.countDown();
            patch.get(20, TimeUnit.SECONDS);
            delete.get(20, TimeUnit.SECONDS);
            assertThat(deleteWaitedForPatch).isTrue();
        } finally {
            resumePatch.countDown();
            executor.shutdownNow();
        }

        assertThat(userListRepository.findByUserId(user.id()).stream()
                .map(UserList::getRank)
                .sorted()
                .toList()).containsExactly(1, 2);
    }

    private boolean awaitBackendLockWaitOrCompletion(Future<?> operation, int backendPid) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (operation.isDone()) {
                return false;
            }
            Boolean waitingForLock = jdbcTemplate.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1 FROM pg_stat_activity
                        WHERE pid = ? AND wait_event_type = 'Lock'
                    )
                    """, Boolean.class, backendPid);
            if (Boolean.TRUE.equals(waitingForLock)) {
                return true;
            }
            Thread.onSpinWait();
        }
        throw new AssertionError("Delete transaction neither waited on the owner lock nor completed");
    }

    private void runRankMutationAtBarrier(CountDownLatch ready, CountDownLatch start, Runnable operation) {
        ready.countDown();
        try {
            if (!start.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for concurrent rank mutations to start");
            }
            operation.run();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while waiting to start a rank mutation", exception);
        }
    }

    @Test
    @DisplayName("[createUserList] Should Default Visibility To Public - When Omitted")
    void shouldDefaultVisibilityToPublicWhenOmitted() throws Exception {
        RegisteredUser user = registerUser("createlistdefault");

        mockMvc.perform(createRequest(user, creationBody("My list", null, null)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.visibility").value("PUBLIC"));
    }

    @Test
    @DisplayName("[createUserList] Should Return BadRequest And Not Persist - When Name Is Missing")
    void shouldReturnBadRequestAndNotPersistWhenNameIsMissing() throws Exception {
        RegisteredUser user = registerUser("createlistnoname");

        mockMvc.perform(createRequest(user, "{ \"description\": \"No name here\" }"))
                .andExpect(status().isBadRequest());

        User entity = userRepository.findById(user.id()).orElseThrow();
        assertThat(userListRepository.findByUserId(entity.getId())).isEmpty();
    }

    @Test
    @DisplayName("[createUserList] Should Return BadRequest And Not Persist - When Name Exceeds 255 Characters")
    void shouldReturnBadRequestAndNotPersistWhenNameExceeds255Characters() throws Exception {
        RegisteredUser user = registerUser("createlistnametoolong");

        mockMvc.perform(createRequest(user, creationBody("a".repeat(256), null, null)))
                .andExpect(status().isBadRequest());

        User entity = userRepository.findById(user.id()).orElseThrow();
        assertThat(userListRepository.findByUserId(entity.getId())).isEmpty();
    }

    @Test
    @DisplayName("[createUserList] Should Return Created - When Name Is Exactly 255 Characters")
    void shouldReturnCreatedWhenNameIsExactly255Characters() throws Exception {
        RegisteredUser user = registerUser("createlistnamemax");
        String name = "a".repeat(255);

        mockMvc.perform(createRequest(user, creationBody(name, null, null)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value(name));
    }

    @Test
    @DisplayName("[createUserList] Should Return BadRequest And Not Persist - When Description Exceeds 400 Characters")
    void shouldReturnBadRequestAndNotPersistWhenDescriptionExceeds400Characters() throws Exception {
        RegisteredUser user = registerUser("createlistdesctoolong");

        mockMvc.perform(createRequest(user, creationBody("My list", "a".repeat(401), null)))
                .andExpect(status().isBadRequest());

        User entity = userRepository.findById(user.id()).orElseThrow();
        assertThat(userListRepository.findByUserId(entity.getId())).isEmpty();
    }

    @Test
    @DisplayName("[createUserList] Should Return Created - When Description Is Exactly 400 Characters")
    void shouldReturnCreatedWhenDescriptionIsExactly400Characters() throws Exception {
        RegisteredUser user = registerUser("createlistdescmax");
        String description = "a".repeat(400);

        mockMvc.perform(createRequest(user, creationBody("My list", description, null)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.description").value(description));
    }

    @Test
    @DisplayName("[createUserList] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForCreate() throws Exception {
        RegisteredUser user = registerUser("createlistnoauth");

        mockMvc.perform(post("/users/me/lists")
                        .cookie(user.csrfToken())
                        .header("X-XSRF-TOKEN", user.csrfToken().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(creationBody("My list", null, null)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[createUserList] Should Return Forbidden - When Csrf Token Is Missing")
    void shouldReturnForbiddenWhenCsrfTokenIsMissingForCreate() throws Exception {
        RegisteredUser user = registerUser("createlistnocsrf");

        mockMvc.perform(post("/users/me/lists")
                        .cookie(user.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(creationBody("My list", null, null)))
                .andExpect(status().isForbidden());
    }

    @Test
    void shouldRecoverListPublicationsByActorEndpointAndRequest() throws Exception {
        RegisteredUser owner = registerUser("listkeyowner");
        RegisteredUser other = registerUser("listkeyother");
        String key = UUID.randomUUID().toString();
        String empty = creationBody("Private idempotent list", null, UserListVisibility.PRIVATE);
        String bulk = bulkCreationBody("Private idempotent list", null, UserListVisibility.PRIVATE,
                "[" + contentRefJson("100", "MOVIE") + "]");
        MvcResult emptyCreation = mockMvc.perform(createRequest(owner, empty).header("Idempotency-Key", key))
                .andExpect(status().isCreated()).andReturn();
        String id = com.jayway.jsonpath.JsonPath.read(emptyCreation.getResponse().getContentAsString(), "$.id");
        mockMvc.perform(createRequest(owner, empty).header("Idempotency-Key", key))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(id));
        mockMvc.perform(createRequest(owner, empty.replace("Private", "Changed")).header("Idempotency-Key", key))
                .andExpect(status().isConflict());
        mockMvc.perform(createRequest(other, empty).header("Idempotency-Key", key))
                .andExpect(status().isCreated());
        assertThat(userListRepository.findByUserId(other.id())).hasSize(1);
        assertThat(userListRepository.findByUserId(other.id()).getFirst().getId().toString()).isNotEqualTo(id);
        MvcResult bulkCreation = mockMvc.perform(createBulkRequest(owner, bulk).header("Idempotency-Key", key))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.items.length()").value(1)).andReturn();
        String bulkId = com.jayway.jsonpath.JsonPath.read(bulkCreation.getResponse().getContentAsString(), "$.id");
        mockMvc.perform(createBulkRequest(owner, bulk).header("Idempotency-Key", key))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(bulkId))
                .andExpect(jsonPath("$.items.length()").value(1));
        assertThat(userListRepository.findByUserId(owner.id())).hasSize(2);
        assertThat(userListItemRepository.findByUserListIdOrderByPositionAsc(UUID.fromString(bulkId))).hasSize(1);
    }

    // ---------- POST /users/me/lists/bulk ----------

    @Test
    @DisplayName("[createUserListWithItems] Should Return Created And Persist The List With Items In Order - When Payload Is Valid")
    void shouldReturnCreatedAndPersistTheListWithItemsInOrderWhenPayloadIsValid() throws Exception {
        RegisteredUser user = registerUser("bulklistok");
        String items = "[" + contentRefJson("100", "MOVIE") + "," + contentRefJson("200", "SERIES") + "]";

        MvcResult result = mockMvc.perform(createBulkRequest(user, bulkCreationBody("My bulk list", "Movies and series", UserListVisibility.PUBLIC, items)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("My bulk list"))
                .andExpect(jsonPath("$.visibility").value("PUBLIC"))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].content.tmdbId").value("100"))
                .andExpect(jsonPath("$.items[0].position").value(1))
                .andExpect(jsonPath("$.items[0].contentState.watchStatus").value("UNWATCHED"))
                .andExpect(jsonPath("$.items[1].content.tmdbId").value("200"))
                .andExpect(jsonPath("$.items[1].position").value(2))
                .andExpect(jsonPath("$.items[1].contentState.watchStatus").value("UNKNOWN"))
                .andReturn();

        String listId = com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.id");
        assertThat(userListItemRepository.findByUserListIdOrderByPositionAsc(UUID.fromString(listId))).hasSize(2);
    }

    @Test
    @DisplayName("[createUserListWithItems] Should Default Visibility To Public - When Omitted")
    void shouldDefaultVisibilityToPublicWhenOmittedOnBulkCreate() throws Exception {
        RegisteredUser user = registerUser("bulklistdefault");
        String items = "[" + contentRefJson("100", "MOVIE") + "]";

        mockMvc.perform(createBulkRequest(user, bulkCreationBody("My list", null, null, items)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.visibility").value("PUBLIC"));
    }

    @Test
    @DisplayName("[createUserListWithItems] Should Return BadRequest And Not Persist - When Items Is Empty")
    void shouldReturnBadRequestAndNotPersistWhenItemsIsEmpty() throws Exception {
        RegisteredUser user = registerUser("bulklistempty");

        mockMvc.perform(createBulkRequest(user, bulkCreationBody("My list", null, UserListVisibility.PUBLIC, "[]")))
                .andExpect(status().isBadRequest());

        User entity = userRepository.findById(user.id()).orElseThrow();
        assertThat(userListRepository.findByUserId(entity.getId())).isEmpty();
    }

    @Test
    @DisplayName("[createUserListWithItems] Should Return BadRequest And Not Persist - When Name Is Missing")
    void shouldReturnBadRequestAndNotPersistWhenNameIsMissingOnBulkCreate() throws Exception {
        RegisteredUser user = registerUser("bulklistnoname");
        String body = "{ \"items\": [" + contentRefJson("100", "MOVIE") + "] }";

        mockMvc.perform(createBulkRequest(user, body))
                .andExpect(status().isBadRequest());

        User entity = userRepository.findById(user.id()).orElseThrow();
        assertThat(userListRepository.findByUserId(entity.getId())).isEmpty();
    }

    @Test
    @DisplayName("[createUserListWithItems] Should Return BadRequest And Not Persist - When Name Exceeds 255 Characters")
    void shouldReturnBadRequestAndNotPersistWhenNameExceeds255CharactersOnBulkCreate() throws Exception {
        RegisteredUser user = registerUser("bulklistnametoolong");
        String items = "[" + contentRefJson("100", "MOVIE") + "]";

        mockMvc.perform(createBulkRequest(user, bulkCreationBody("a".repeat(256), null, UserListVisibility.PUBLIC, items)))
                .andExpect(status().isBadRequest());

        User entity = userRepository.findById(user.id()).orElseThrow();
        assertThat(userListRepository.findByUserId(entity.getId())).isEmpty();
    }

    @Test
    @DisplayName("[createUserListWithItems] Should Return BadRequest And Not Persist - When Description Exceeds 400 Characters")
    void shouldReturnBadRequestAndNotPersistWhenDescriptionExceeds400CharactersOnBulkCreate() throws Exception {
        RegisteredUser user = registerUser("bulklistdesctoolong");
        String items = "[" + contentRefJson("100", "MOVIE") + "]";

        mockMvc.perform(createBulkRequest(user, bulkCreationBody("My list", "a".repeat(401), UserListVisibility.PUBLIC, items)))
                .andExpect(status().isBadRequest());

        User entity = userRepository.findById(user.id()).orElseThrow();
        assertThat(userListRepository.findByUserId(entity.getId())).isEmpty();
    }

    @Test
    @DisplayName("[createUserListWithItems] Should Return Conflict And Not Persist The List - When The Same Content Appears Twice")
    void shouldReturnConflictAndNotPersistTheListWhenTheSameContentAppearsTwice() throws Exception {
        RegisteredUser user = registerUser("bulklistduplicate");
        String items = "[" + contentRefJson("100", "MOVIE") + "," + contentRefJson("100", "MOVIE") + "]";

        mockMvc.perform(createBulkRequest(user, bulkCreationBody("My list", null, UserListVisibility.PUBLIC, items)))
                .andExpect(status().isConflict());

        User entity = userRepository.findById(user.id()).orElseThrow();
        assertThat(userListRepository.findByUserId(entity.getId())).isEmpty();
    }

    @Test
    @DisplayName("[createUserListWithItems] Should Return 400 And Create No List - When Submitted Items Span More Than One Content Type Group")
    void shouldReturn400AndCreateNoListWhenSubmittedItemsSpanMoreThanOneContentTypeGroup() throws Exception {
        RegisteredUser user = registerUser("bulkgroupmismatch");

        String body = """
                {
                    "name": "Mixed bulk list",
                    "items": [
                        { "tmdbId": "550", "type": "MOVIE" },
                        { "type": "EPISODE", "seriesTmdbId": "1396", "seasonNumber": 1, "episodeNumber": 1 }
                    ]
                }
                """;

        mockMvc.perform(createBulkRequest(user, body))
                .andExpect(status().isBadRequest());

        assertThat(userListRepository.findByUserId(user.id(), org.springframework.data.domain.Pageable.unpaged()).getContent())
                .isEmpty();
    }

    @Test
    @DisplayName("[createUserListWithItems] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForBulkCreate() throws Exception {
        RegisteredUser user = registerUser("bulklistnoauth");
        String items = "[" + contentRefJson("100", "MOVIE") + "]";

        mockMvc.perform(post("/users/me/lists/bulk")
                        .cookie(user.csrfToken())
                        .header("X-XSRF-TOKEN", user.csrfToken().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bulkCreationBody("My list", null, UserListVisibility.PUBLIC, items)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[createUserListWithItems] Should Return Forbidden - When Csrf Token Is Missing")
    void shouldReturnForbiddenWhenCsrfTokenIsMissingForBulkCreate() throws Exception {
        RegisteredUser user = registerUser("bulklistnocsrf");
        String items = "[" + contentRefJson("100", "MOVIE") + "]";

        mockMvc.perform(post("/users/me/lists/bulk")
                        .cookie(user.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bulkCreationBody("My list", null, UserListVisibility.PUBLIC, items)))
                .andExpect(status().isForbidden());
    }

    // ---------- PATCH /lists/{listId} ----------

    @Test
    @DisplayName("[updateUserList] Should Return Ok And Update The Fields - When Payload Is Valid")
    void shouldReturnOkAndUpdateTheFieldsWhenPayloadIsValid() throws Exception {
        RegisteredUser user = registerUser("updatelistok");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "Old name", true);

        mockMvc.perform(updateRequest(user, list.getId(), patchBody("New name", "New description", UserListVisibility.PRIVATE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("New name"))
                .andExpect(jsonPath("$.description").value("New description"))
                .andExpect(jsonPath("$.visibility").value("PRIVATE"));

        UserList updated = userListRepository.findById(list.getId()).orElseThrow();
        assertThat(updated.getName()).isEqualTo("New name");
    }

    @Test
    @DisplayName("[updateUserList] Should Only Update Description - When Name And Visibility Are Omitted")
    void shouldOnlyUpdateDescriptionWhenNameAndVisibilityAreOmitted() throws Exception {
        RegisteredUser user = registerUser("updatelistdesconly");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "Old name", UserListVisibility.PRIVATE);

        mockMvc.perform(updateRequest(user, list.getId(), patchBody(null, "New description", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Old name"))
                .andExpect(jsonPath("$.description").value("New description"))
                .andExpect(jsonPath("$.visibility").value("PRIVATE"));

        UserList updated = userListRepository.findById(list.getId()).orElseThrow();
        assertThat(updated.getName()).isEqualTo("Old name");
        assertThat(updated.getVisibility()).isEqualTo(UserListVisibility.PRIVATE);
    }

    @Test
    @DisplayName("[updateUserList] Should Not Change Any Field - When Payload Is Empty")
    void shouldNotChangeAnyFieldWhenPayloadIsEmpty() throws Exception {
        RegisteredUser user = registerUser("updatelistempty");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "Old name", UserListVisibility.PRIVATE);

        mockMvc.perform(updateRequest(user, list.getId(), "{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Old name"))
                .andExpect(jsonPath("$.visibility").value("PRIVATE"));
    }

    @Test
    @DisplayName("[updateUserList] Should Return BadRequest - When Name Is Blank")
    void shouldReturnBadRequestWhenNameIsBlankOnUpdate() throws Exception {
        RegisteredUser user = registerUser("updatelistblankname");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "Old name", true);

        mockMvc.perform(updateRequest(user, list.getId(), patchBody("   ", null, null)))
                .andExpect(status().isBadRequest());

        UserList untouched = userListRepository.findById(list.getId()).orElseThrow();
        assertThat(untouched.getName()).isEqualTo("Old name");
    }

    @Test
    @DisplayName("[updateUserList] Should Return BadRequest And Not Persist - When Name Exceeds 255 Characters")
    void shouldReturnBadRequestAndNotPersistWhenNameExceeds255CharactersOnUpdate() throws Exception {
        RegisteredUser user = registerUser("updatelistnametoolong");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "Old name", true);

        mockMvc.perform(updateRequest(user, list.getId(), patchBody("a".repeat(256), null, null)))
                .andExpect(status().isBadRequest());

        UserList untouched = userListRepository.findById(list.getId()).orElseThrow();
        assertThat(untouched.getName()).isEqualTo("Old name");
    }

    @Test
    @DisplayName("[updateUserList] Should Return BadRequest And Not Persist - When Description Exceeds 400 Characters")
    void shouldReturnBadRequestAndNotPersistWhenDescriptionExceeds400CharactersOnUpdate() throws Exception {
        RegisteredUser user = registerUser("updatelistdesctoolong");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "Old name", true);

        mockMvc.perform(updateRequest(user, list.getId(), patchBody(null, "a".repeat(401), null)))
                .andExpect(status().isBadRequest());

        UserList untouched = userListRepository.findById(list.getId()).orElseThrow();
        assertThat(untouched.getDescription()).isNull();
    }

    @Test
    @DisplayName("[updateUserList] Should Return NotFound - When List Does Not Exist")
    void shouldReturnNotFoundWhenListDoesNotExist() throws Exception {
        RegisteredUser user = registerUser("updatelistnotfound");

        mockMvc.perform(updateRequest(user, UUID.randomUUID(), patchBody("New name", null, null)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("List not found"));
    }

    @Test
    @DisplayName("[updateUserList] Should Return NotFound - When List Belongs To A Different User")
    void shouldReturnNotFoundWhenListBelongsToADifferentUser() throws Exception {
        RegisteredUser owner = registerUser("updatelistowner");
        RegisteredUser intruder = registerUser("updatelistintruder");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        UserList list = persistList(ownerEntity, "Owner's list", true);

        mockMvc.perform(updateRequest(intruder, list.getId(), patchBody("Hijacked", null, null)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("List not found"));

        UserList untouched = userListRepository.findById(list.getId()).orElseThrow();
        assertThat(untouched.getName()).isEqualTo("Owner's list");
    }

    @Test
    @DisplayName("[updateUserList] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForUpdate() throws Exception {
        RegisteredUser user = registerUser("updatelistnoauth");

        mockMvc.perform(patch("/lists/" + UUID.randomUUID())
                        .cookie(user.csrfToken())
                        .header("X-XSRF-TOKEN", user.csrfToken().getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(patchBody("New name", null, null)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[updateUserList] Should Return Forbidden - When Csrf Token Is Missing")
    void shouldReturnForbiddenWhenCsrfTokenIsMissingForUpdate() throws Exception {
        RegisteredUser user = registerUser("updatelistnocsrf");

        mockMvc.perform(patch("/lists/" + UUID.randomUUID())
                        .cookie(user.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(patchBody("New name", null, null)))
                .andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("[removeItem] Should Return One 204 And One 404 - When The Same Item Is Deleted Concurrently")
    void shouldCloseTheGapOnceWhenTwoRequestsDeleteTheSameItem(boolean nested) throws Exception {
        RegisteredUser actor = registerUser(nested ? "delete-nested-race" : "delete-content-race");
        User owner = userRepository.findById(actor.id()).orElseThrow();
        UserList parent = persistList(owner, "Parent", true);
        UserList child = nested ? persistList(owner, "Child", true) : null;
        UserListItem removed = nested
                ? persistNestedListItem(parent, child, 1)
                : persistContentItem(parent, "550", 1);
        UserListItem retained = nested
                ? persistNestedListItem(parent, persistList(owner, "Retained child", true), 2)
                : persistContentItem(parent, "680", 2);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            List<Future<MvcResult>> requests = new TransactionTemplate(transactionManager).execute(status -> {
                jdbcTemplate.queryForObject("SELECT id FROM users WHERE id = ? FOR UPDATE", UUID.class, actor.id());
                int blockerPid = jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class);
                List<Future<MvcResult>> pending = List.of(
                        executor.submit(() -> deleteListItem(actor, parent.getId(), removed.getId())),
                        executor.submit(() -> deleteListItem(actor, parent.getId(), removed.getId())));
                awaitTwoListItemDeletes(blockerPid);
                return pending;
            });
            MvcResult first = requests.get(0).get(20, TimeUnit.SECONDS);
            MvcResult second = requests.get(1).get(20, TimeUnit.SECONDS);
            assertThat(List.of(first.getResponse().getStatus(), second.getResponse().getStatus()))
                    .containsExactlyInAnyOrder(204, 404);
            MvcResult missing = first.getResponse().getStatus() == 404 ? first : second;
            assertThat(missing.getResponse().getContentAsString()).contains("List item not found");
        }

        assertThat(userListItemRepository.findById(removed.getId())).isEmpty();
        assertThat(userListItemRepository.findByUserListIdOrderByPositionAsc(parent.getId()))
                .extracting(UserListItem::getId, UserListItem::getPosition)
                .containsExactly(tuple(retained.getId(), 1));
        if (nested) {
            assertThat(userListRepository.findById(child.getId())).isPresent();
        }
    }

    private MvcResult deleteListItem(RegisteredUser actor, UUID listId, UUID itemId) throws Exception {
        return mockMvc.perform(delete("/lists/{listId}/items/{itemId}", listId, itemId)
                .cookie(actor.accessToken(), actor.csrfToken())
                .header("X-XSRF-TOKEN", actor.csrfToken().getValue())).andReturn();
    }

    private void awaitTwoListItemDeletes(int blockerPid) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            jdbcTemplate.execute("SELECT pg_stat_clear_snapshot()");
            Integer waiting = jdbcTemplate.queryForObject("""
                    WITH RECURSIVE waiting(pid) AS (
                        SELECT pid FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))
                        UNION
                        SELECT activity.pid FROM pg_stat_activity activity JOIN waiting blocker
                            ON blocker.pid = ANY(pg_blocking_pids(activity.pid))
                    )
                    SELECT count(*) FROM waiting
                    """, Integer.class, blockerPid);
            if (waiting != null && waiting == 2) {
                return;
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
        throw new AssertionError("Both DELETE requests must be waiting before releasing the owner lock");
    }

    // ---------- DELETE /lists/{listId} ----------

    @Test
    @DisplayName("[deleteUserList] Should Return NoContent And Remove The List - When Owned By The User")
    void shouldReturnNoContentAndRemoveTheListWhenOwnedByTheUser() throws Exception {
        RegisteredUser user = registerUser("deletelistok");
        User entity = userRepository.findById(user.id()).orElseThrow();
        UserList list = persistList(entity, "My list", true);

        mockMvc.perform(deleteRequest(user, list.getId()))
                .andExpect(status().isNoContent());

        assertThat(userListRepository.findById(list.getId())).isEmpty();
    }

    @Test
    @DisplayName("[deleteUserList] Should Close The Position Gap In The Parent List - When The Deleted List Is Nested As A Child Item")
    void shouldCloseThePositionGapInTheParentListWhenTheDeletedListIsNestedAsAChildItem() throws Exception {
        RegisteredUser owner = registerUser("deletenestedlistowner");
        RegisteredUser childOwner = registerUser("deletenestedlistchildowner");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        User childOwnerEntity = userRepository.findById(childOwner.id()).orElseThrow();
        UserList listOfLists = persistList(ownerEntity, "List of lists", true);
        UserList childA = persistList(childOwnerEntity, "Nested A", true);
        UserList childB = persistList(childOwnerEntity, "Nested B", true);
        UserList childC = persistList(childOwnerEntity, "Nested C", true);
        persistNestedListItem(listOfLists, childA, 1);
        UserListItem itemB = persistNestedListItem(listOfLists, childB, 2);
        persistNestedListItem(listOfLists, childC, 3);

        mockMvc.perform(deleteRequest(childOwner, childB.getId()))
                .andExpect(status().isNoContent());

        assertThat(userListRepository.findById(childB.getId())).isEmpty();
        assertThat(userListItemRepository.findById(itemB.getId())).isEmpty();
        List<UserListItem> remaining = userListItemRepository.findByUserListIdOrderByPositionAsc(listOfLists.getId());
        assertThat(remaining).extracting(item -> item.getChildList().getId(), UserListItem::getPosition)
                .containsExactly(
                        tuple(childA.getId(), 1),
                        tuple(childC.getId(), 2));
    }

    @Test
    @DisplayName("[deleteUserList] Should Return NotFound - When List Does Not Exist")
    void shouldReturnNotFoundWhenListDoesNotExistOnDelete() throws Exception {
        RegisteredUser user = registerUser("deletelistnotfound");

        mockMvc.perform(deleteRequest(user, UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("List not found"));
    }

    @Test
    @DisplayName("[deleteUserList] Should Return NotFound - When List Belongs To A Different User")
    void shouldReturnNotFoundWhenListBelongsToADifferentUserOnDelete() throws Exception {
        RegisteredUser owner = registerUser("deletelistowner");
        RegisteredUser intruder = registerUser("deletelistintruder");
        User ownerEntity = userRepository.findById(owner.id()).orElseThrow();
        UserList list = persistList(ownerEntity, "Owner's list", true);

        mockMvc.perform(deleteRequest(intruder, list.getId()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("List not found"));

        assertThat(userListRepository.findById(list.getId())).isPresent();
    }

    @Test
    @DisplayName("[deleteUserList] Should Return Unauthorized - When No Access Token Cookie Is Present")
    void shouldReturnUnauthorizedWhenNoAccessTokenCookieIsPresentForDelete() throws Exception {
        RegisteredUser user = registerUser("deletelistnoauth");

        mockMvc.perform(delete("/lists/" + UUID.randomUUID())
                        .cookie(user.csrfToken())
                        .header("X-XSRF-TOKEN", user.csrfToken().getValue()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("[deleteUserList] Should Return Forbidden - When Csrf Token Is Missing")
    void shouldReturnForbiddenWhenCsrfTokenIsMissingForDelete() throws Exception {
        RegisteredUser user = registerUser("deletelistnocsrf");

        mockMvc.perform(delete("/lists/" + UUID.randomUUID())
                        .cookie(user.accessToken()))
                .andExpect(status().isForbidden());
    }
}
