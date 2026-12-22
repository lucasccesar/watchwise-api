package com.watchwise.watchwise_api.user.service.impl;

import com.watchwise.watchwise_api.common.dto.GenreCountDTO;
import com.watchwise.watchwise_api.common.exception.BadRequestException;
import com.watchwise.watchwise_api.common.exception.ConflictException;
import com.watchwise.watchwise_api.common.exception.ForbiddenException;
import com.watchwise.watchwise_api.common.exception.NotFoundException;
import com.watchwise.watchwise_api.auth.service.RefreshTokenService;
import com.watchwise.watchwise_api.common.exception.UnauthorizedException;
import com.watchwise.watchwise_api.common.pagination.PageRequestFactory;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.diarycompletion.service.DiaryCompletionService;
import com.watchwise.watchwise_api.diaryentry.repository.DiaryEntryRepository;
import com.watchwise.watchwise_api.follower.entity.FollowStatus;
import com.watchwise.watchwise_api.follower.repository.FollowerRepository;
import com.watchwise.watchwise_api.follower.service.FollowerService;
import com.watchwise.watchwise_api.user.dto.DeleteAccountDTO;
import com.watchwise.watchwise_api.user.dto.LoginUserDTO;
import com.watchwise.watchwise_api.user.dto.PatchUserDTO;
import com.watchwise.watchwise_api.user.dto.PostUserDTO;
import com.watchwise.watchwise_api.user.dto.PublicUserProfileDTO;
import com.watchwise.watchwise_api.user.dto.UserPreviewDTO;
import com.watchwise.watchwise_api.user.dto.UserResponseDTO;
import com.watchwise.watchwise_api.user.dto.SessionIdentityDTO;
import com.watchwise.watchwise_api.user.service.AuthenticatedUser;
import com.watchwise.watchwise_api.user.service.RegistrationStartResult;
import com.watchwise.watchwise_api.user.dto.ViewerProfileRelation;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.mapper.UserMapper;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import com.watchwise.watchwise_api.user.service.UserService;
import com.watchwise.watchwise_api.user.service.EmailConfirmationService;
import com.watchwise.watchwise_api.user.service.UserAccountDeletionService;
import com.watchwise.watchwise_api.user.service.UserVisibilityService;
import com.watchwise.watchwise_api.userblock.entity.UserBlockRelationship;
import com.watchwise.watchwise_api.userblock.service.UserBlockAccessService;
import io.micrometer.common.util.StringUtils;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {
    private final UserMapper userMapper;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenService refreshTokenService;
    private final FollowerService followerService;
    private final PageRequestFactory pageRequestFactory;
    private final DiaryEntryRepository diaryEntryRepository;
    private final FollowerRepository followerRepository;
    private final UserVisibilityService userVisibilityService;
    private final UserBlockAccessService userBlockAccessService;
    private final UserAccountDeletionService userAccountDeletionService;
    private final EmailConfirmationService emailConfirmationService;
    private final DiaryCompletionService diaryCompletionService;

    @PersistenceContext
    private EntityManager entityManager;

    static final int MIN_USERNAME_LENGTH = 3;
    static final int WATCH_TIME_WINDOW_DAYS = 30;
    static final String DUMMY_PASSWORD_HASH =
            "$2a$10$CwTycUXWue0Thq9StjUM0uJ8Pki7Q0OFPHiOEyDkQksJ0FUmnQWly";
    static final Set<String> ISO_LANGUAGES = Set.of(Locale.getISOLanguages());
    static final Set<String> ISO_COUNTRIES = Set.of(Locale.getISOCountries());

    @Override
    @Transactional
    public RegistrationStartResult startRegistration(PostUserDTO postUserDTO) {

        String trimmedUsername = postUserDTO.username().trim();
        validateUsernameLength(trimmedUsername);
        String trimmedName = postUserDTO.name() == null ? null : postUserDTO.name().trim();
        validateName(trimmedName);

        User mapperUser = userMapper.postUserDtoToUser(postUserDTO);
        mapperUser.setPassword(passwordEncoder.encode(postUserDTO.password()));
        mapperUser.setEmail(postUserDTO.email().toLowerCase().trim());
        mapperUser.setUsername(trimmedUsername);
        mapperUser.setName(trimmedName);
        mapperUser.setIsEmailVerified(false);
        LocalDateTime now = LocalDateTime.now();
        mapperUser.setCreatedAt(now);
        mapperUser.setUpdatedAt(now);

        if (userRepository.findByEmailOrPendingEmailIgnoreCaseForUpdate(mapperUser.getEmail()).isPresent()) {
            throw new ConflictException("Email already in use");
        }
        if (userRepository.findByUsernameIgnoreCase(mapperUser.getUsername()).isPresent()) {
            throw new ConflictException("Username already in use");
        }

        return emailConfirmationService.startRegistration(mapperUser);
    }

    @Override
    @Transactional
    public UserResponseDTO updateUser(User user, PatchUserDTO patchUserDTO) {
        User currentUser = userRepository.findByIdForUpdate(user.getId())
                .orElseThrow(() -> new NotFoundException("User not found"));
        entityManager.refresh(currentUser);
        boolean becamePublic = Boolean.TRUE.equals(patchUserDTO.isProfilePublic())
                && !Boolean.TRUE.equals(currentUser.getIsProfilePublic());
        boolean calendarPreferencesChanged = (patchUserDTO.preferredLanguage() != null
                        && !patchUserDTO.preferredLanguage().equals(currentUser.getPreferredLanguage()))
                || (patchUserDTO.preferredRegion() != null
                        && !patchUserDTO.preferredRegion().equals(currentUser.getPreferredRegion()));
        CredentialChanges credentialChanges = resolveCredentialChanges(currentUser, patchUserDTO);
        if (credentialChanges.touchesCredentials()) {
            requireCurrentPassword(currentUser, patchUserDTO.currentPassword());
        }
        if (credentialChanges.changesEmail()) {
            emailConfirmationService.requireDeliveryConfigured();
            if (userRepository.existsEmailOrPendingEmailByAnotherUser(currentUser.getId(), credentialChanges.newEmail())) {
                throw new ConflictException("Email already in use");
            }
        }
        applyPatch(currentUser, patchUserDTO, credentialChanges);
        if (calendarPreferencesChanged) {
            diaryCompletionService.invalidateScheduleScopes(currentUser.getId());
        }
        currentUser.setUpdatedAt(LocalDateTime.now());

        UserResponseDTO response;
        try {
            User saved = userRepository.saveAndFlush(currentUser);
            if (becamePublic) {
                followerService.acceptAllPendingFollowRequestsFor(saved);
            }
            response = toUserResponseDto(saved, computeProfileStats(saved.getId()));
        } catch (DataIntegrityViolationException e) {
            throw mapUniqueConstraintViolation(e);
        }

        if (credentialChanges.changesPassword()) {
            currentUser.setAuthVersion(currentUser.getAuthVersion() + 1);
            currentUser.setSessionsInvalidatedAt(LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS));
            revokeRefreshTokensAfterCommit(currentUser.getId());
        }
        if (credentialChanges.changesEmail()) {
            emailConfirmationService.issueAndSend(currentUser);
        }

        return response;
    }

    private void revokeRefreshTokensAfterCommit(UUID userId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            refreshTokenService.revokeAllRefreshTokens(userId);
            return;
        }

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                refreshTokenService.revokeAllRefreshTokens(userId);
            }
        });
    }

    @Override
    public CredentialCheck checkCredentialChanges(UUID id, PatchUserDTO patchUserDTO) {
        User user = userRepository.findById(id).orElseThrow(() -> new NotFoundException("User not found"));
        boolean touchesCredentials = resolveCredentialChanges(user, patchUserDTO).touchesCredentials();
        return new CredentialCheck(user, touchesCredentials);
    }

    private void applyPatch(User user, PatchUserDTO patchUserDTO, CredentialChanges credentialChanges) {
        if (patchUserDTO.username() != null) {
            String newUsername = patchUserDTO.username().trim();
            validateUsernameLength(newUsername);
            if (!newUsername.equals(user.getUsername())) {
                user.setUsername(newUsername);
            }
        }

        if (patchUserDTO.name() != null) {
            String newName = patchUserDTO.name().trim();
            validateName(newName);
            if (!newName.equals(user.getName())) {
                user.setName(newName);
            }
        }

        if (credentialChanges.changesEmail()) {
            user.setPendingEmail(credentialChanges.newEmail());
        }

        if (credentialChanges.changesPassword()) {
            user.setPassword(passwordEncoder.encode(patchUserDTO.password()));
        }

        if (credentialChanges.touchesCredentials()) {
            user.setPasswordResetTokenHash(null);
            user.setPasswordResetExpiresAt(null);
        }

        if (patchUserDTO.description() != null && !patchUserDTO.description().equals(user.getDescription())) {
            user.setDescription(patchUserDTO.description());
        }

        if (patchUserDTO.profilePicture() != null && !patchUserDTO.profilePicture().equals(user.getProfilePicture())) {
            user.setProfilePicture(patchUserDTO.profilePicture());
        }

        if (patchUserDTO.banner() != null && !patchUserDTO.banner().equals(user.getBanner())) {
            user.setBanner(patchUserDTO.banner());
        }

        if (patchUserDTO.preferredLanguage() != null && !patchUserDTO.preferredLanguage().equals(user.getPreferredLanguage())) {
            validatePreferredLanguage(patchUserDTO.preferredLanguage());
            user.setPreferredLanguage(patchUserDTO.preferredLanguage());
        }

        if (patchUserDTO.preferredRegion() != null && !patchUserDTO.preferredRegion().equals(user.getPreferredRegion())) {
            validatePreferredRegion(patchUserDTO.preferredRegion());
            user.setPreferredRegion(patchUserDTO.preferredRegion());
        }

        if (patchUserDTO.isProfilePublic() != null && !patchUserDTO.isProfilePublic().equals(user.getIsProfilePublic())) {
            user.setIsProfilePublic(patchUserDTO.isProfilePublic());
        }

    }

    private void validateUsernameLength(String trimmedUsername) {
        if (trimmedUsername.length() < MIN_USERNAME_LENGTH) {
            throw new BadRequestException("Username must be at least " + MIN_USERNAME_LENGTH + " characters long");
        }
    }

    private void validatePreferredLanguage(String preferredLanguage) {
        String language = preferredLanguage.substring(0, 2);
        String region = preferredLanguage.substring(3);
        if (!ISO_LANGUAGES.contains(language) || !ISO_COUNTRIES.contains(region)) {
            throw new BadRequestException("preferredLanguage must be a real language-region combination, e.g. en-US");
        }
    }

    private void validatePreferredRegion(String preferredRegion) {
        if (!ISO_COUNTRIES.contains(preferredRegion)) {
            throw new BadRequestException("preferredRegion must be a real ISO 3166-1 alpha-2 code, e.g. US");
        }
    }

    private void requireCurrentPassword(User user, String currentPassword) {
        if (StringUtils.isEmpty(currentPassword)) {
            throw new BadRequestException("currentPassword must be provided to change password or email");
        }
        if (!passwordEncoder.matches(currentPassword, user.getPassword())) {
            throw new UnauthorizedException("Invalid password");
        }
    }

    private CredentialChanges resolveCredentialChanges(User user, PatchUserDTO patchUserDTO) {
        if (patchUserDTO.email() != null && patchUserDTO.email().isBlank()) {
            throw new BadRequestException("Email must not be blank");
        }
        String newEmail = patchUserDTO.email() != null ? patchUserDTO.email().trim().toLowerCase() : null;
        boolean changesEmail = newEmail != null && !newEmail.equals(user.getEmail());
        boolean changesPassword = patchUserDTO.password() != null
                && !passwordEncoder.matches(patchUserDTO.password(), user.getPassword());
        return new CredentialChanges(newEmail, changesEmail, changesPassword);
    }

    private record CredentialChanges(String newEmail, boolean changesEmail, boolean changesPassword) {
        boolean touchesCredentials() {
            return changesEmail || changesPassword;
        }
    }

    private ConflictException mapUniqueConstraintViolation(DataIntegrityViolationException e) {
        String constraintName = extractConstraintName(e);

        if ("uq_users_username".equals(constraintName)) {
            return new ConflictException("Username already in use");
        }
        if ("uq_users_email".equals(constraintName)) {
            return new ConflictException("Email already in use");
        }
        if ("uq_users_effective_email".equals(constraintName)) {
            return new ConflictException("Email already in use");
        }
        return new ConflictException("Username or email already in use");
    }

    @Override
    public PublicUserProfileDTO getUserById(UUID viewerId, UUID targetUserId) {
        User foundUser = userRepository.findById(targetUserId)
                .orElseThrow(() -> new NotFoundException("User not found"));

        UserBlockRelationship blockRelationship = userBlockAccessService.relationship(viewerId, targetUserId);
        if (blockRelationship != UserBlockRelationship.NONE) {
            return new PublicUserProfileDTO(
                    foundUser.getId(), foundUser.getUsername(), foundUser.getName(),
                    null, null, null, null, null, null, null, null, null, null, null, null,
                    null, null, null, blockRelationship, true);
        }

        try {
            userVisibilityService.assertCanView(viewerId, targetUserId);
        } catch (ForbiddenException exception) {
            if (!targetUserId.equals(viewerId) && !Boolean.TRUE.equals(foundUser.getIsProfilePublic())) {
                return privateProfileWithVisibleBio(foundUser);
            }
            throw exception;
        }

        ProfileStats stats = computeProfileStats(targetUserId);
        PublicUserProfileDTO profile = userMapper.userToPublicUserProfileDto(foundUser, stats.totalMinutesWatchedMovies(),
                stats.totalMinutesWatchedEpisodes(), stats.minutesWatchedMoviesLast30Days(),
                stats.minutesWatchedEpisodesLast30Days(), stats.totalTheaterVisits(), stats.genreCountsMovies(),
                stats.genreCountsSeries(), stats.followersCount(), stats.followingCount());
        return new PublicUserProfileDTO(profile.id(), profile.username(), profile.name(), profile.description(),
                profile.profilePicture(), profile.isProfilePublic(), profile.createdAt(),
                profile.totalMinutesWatchedMovies(), profile.totalMinutesWatchedEpisodes(),
                profile.minutesWatchedMoviesLast30Days(), profile.minutesWatchedEpisodesLast30Days(),
                profile.totalTheaterVisits(), profile.genreCountsMovies(), profile.genreCountsSeries(),
                profile.banner(), profile.followersCount(), profile.followingCount(),
                resolveViewerProfileRelation(viewerId, targetUserId), UserBlockRelationship.NONE, false);
    }

    private PublicUserProfileDTO privateProfileWithVisibleBio(User user) {
        long followersCount = followerRepository.countByFollowedIdAndStatus(user.getId(), FollowStatus.ACCEPTED);
        long followingCount = followerRepository.countByFollowerIdAndStatus(user.getId(), FollowStatus.ACCEPTED);
        return new PublicUserProfileDTO(user.getId(), user.getUsername(), user.getName(), user.getDescription(),
                user.getProfilePicture(), user.getIsProfilePublic(), null, null, null, null, null, null,
                null, null, user.getBanner(), followersCount, followingCount, ViewerProfileRelation.NOT_FOLLOWING,
                UserBlockRelationship.NONE, false);
    }

    private ViewerProfileRelation resolveViewerProfileRelation(UUID viewerId, UUID targetUserId) {
        if (viewerId.equals(targetUserId)) {
            return ViewerProfileRelation.SELF;
        }
        return followerRepository.findByFollowerIdAndFollowedId(viewerId, targetUserId)
                .filter(follower -> follower.getStatus() == FollowStatus.ACCEPTED)
                .map(follower -> ViewerProfileRelation.FOLLOWING)
                .orElse(ViewerProfileRelation.NOT_FOLLOWING);
    }

    private void validateName(String trimmedName) {
        if (trimmedName == null || trimmedName.isEmpty()) {
            throw new BadRequestException("Name must be provided");
        }
    }

    @Override
    public UserResponseDTO getCurrentUser(UUID id) {
        User user = userRepository.findById(id).orElseThrow(() -> new NotFoundException("User not found"));

        return toUserResponseDto(user, computeProfileStats(id));
    }

    @Override
    public SessionIdentityDTO getSessionIdentity(UUID id) {
        return userRepository.findSessionIdentityById(id)
                .orElseThrow(() -> new NotFoundException("User not found"));
    }

    @Override
    @Transactional
    public UserResponseDTO removeBanner(UUID id) {
        User user = userRepository.findById(id).orElseThrow(() -> new NotFoundException("User not found"));
        if (user.getBanner() == null) {
            return toUserResponseDto(user, computeProfileStats(id));
        }
        user.setBanner(null);
        user.setUpdatedAt(LocalDateTime.now());
        User saved = userRepository.save(user);
        return toUserResponseDto(saved, computeProfileStats(id));
    }

    @Override
    public Page<UserPreviewDTO> getUsersByUsername(String username, Integer pageNumber, Integer pageSize) {

        String trimmedUsername = username == null ? null : username.trim();
        if (StringUtils.isEmpty(trimmedUsername)) {
            throw new BadRequestException("Username must be provided");
        }

        PageRequest pageRequest = pageRequestFactory.build(pageNumber, pageSize, null, null);

        return userRepository
                .findByUsernameStartingWithIgnoreCase(trimmedUsername, escapeLikeWildcards(trimmedUsername), pageRequest)
                .map(userMapper::userToUserPreviewDto);
    }

    private String escapeLikeWildcards(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    @Override
    public UserResponseDTO login(LoginUserDTO loginUserDTO) {
        return loginForAuthentication(loginUserDTO).user();
    }

    @Override
    public AuthenticatedUser loginForAuthentication(LoginUserDTO loginUserDTO) {
        String identifier = loginUserDTO.identifier().trim();
        Optional<User> maybeUser = userRepository.findByUsernameIgnoreCase(identifier)
                .or(() -> userRepository.findByEmailIgnoreCase(identifier));

        boolean passwordMatches = passwordEncoder.matches(
                loginUserDTO.password(),
                maybeUser.map(User::getPassword).orElse(DUMMY_PASSWORD_HASH));

        if (maybeUser.isEmpty() || !passwordMatches) {
            throw new UnauthorizedException("Invalid credentials");
        }

        User user = maybeUser.get();
        if (!Boolean.TRUE.equals(user.getIsEmailVerified())) {
            throw new ForbiddenException("Email not verified");
        }

        long authVersion = user.getAuthVersion();
        UserResponseDTO response = toUserResponseDto(user, computeProfileStats(user.getId()));
        return new AuthenticatedUser(response, authVersion);
    }

    @Override
    public Optional<UserResponseDTO> findByEmail(String email) {
        return findByEmailForAuthentication(email).map(AuthenticatedUser::user);
    }

    @Override
    public Optional<AuthenticatedUser> findByEmailForAuthentication(String email) {
        return userRepository.findByEmailIgnoreCase(email.trim())
                .filter(user -> Boolean.TRUE.equals(user.getIsEmailVerified()))
                .map(user -> {
                    long authVersion = user.getAuthVersion();
                    UserResponseDTO response = toUserResponseDto(user, computeProfileStats(user.getId()));
                    return new AuthenticatedUser(response, authVersion);
                });
    }

    @Override
    public long getAuthVersion(UUID userId) {
        return userRepository.findById(userId)
                .map(User::getAuthVersion)
                .orElseThrow(() -> new NotFoundException("User not found"));
    }

    @Override
    public void deleteAccount(UUID id, DeleteAccountDTO request) {
        userAccountDeletionService.deleteAccount(id, request);
    }

    private String extractConstraintName(DataIntegrityViolationException e) {
        Throwable cause = e.getCause();
        if (cause instanceof org.hibernate.exception.ConstraintViolationException cve) {
            return cve.getConstraintName();
        }
        return null;
    }

    private UserResponseDTO toUserResponseDto(User user, ProfileStats stats) {
        return userMapper.userToUserResponseDto(user, stats.totalMinutesWatchedMovies(), stats.totalMinutesWatchedEpisodes(),
                stats.minutesWatchedMoviesLast30Days(), stats.minutesWatchedEpisodesLast30Days(), stats.totalTheaterVisits(),
                stats.genreCountsMovies(), stats.genreCountsSeries(), stats.followersCount(), stats.followingCount());
    }

    private ProfileStats computeProfileStats(UUID userId) {
        LocalDate windowStart = LocalDate.now().minusDays(WATCH_TIME_WINDOW_DAYS);
        LocalDate windowEnd = LocalDate.now();

        long totalMinutesWatchedMovies = diaryEntryRepository
                .sumRuntimeMinutesByUserIdAndContentType(userId, ContentType.MOVIE);
        long totalMinutesWatchedEpisodes = diaryEntryRepository
                .sumRuntimeMinutesByUserIdAndContentType(userId, ContentType.EPISODE);
        long minutesWatchedMoviesLast30Days = diaryEntryRepository
                .sumRuntimeMinutesByUserIdAndContentTypeAndWatchedDateBetween(
                        userId, ContentType.MOVIE, windowStart, windowEnd);
        long minutesWatchedEpisodesLast30Days = diaryEntryRepository
                .sumRuntimeMinutesByUserIdAndContentTypeAndWatchedDateBetween(
                        userId, ContentType.EPISODE, windowStart, windowEnd);
        long totalTheaterVisits = diaryEntryRepository.countByUserIdAndWatchedInTheaterTrue(userId);
        List<GenreCountDTO> genreCountsMovies = toGenreCountDtos(
                diaryEntryRepository.countEntriesByGenreAndUserIdForMovies(userId));
        List<GenreCountDTO> genreCountsSeries = toGenreCountDtos(
                diaryEntryRepository.countDistinctTitlesByGenreAndUserIdForSeries(userId));
        long followersCount = followerRepository.countByFollowedIdAndStatus(userId, FollowStatus.ACCEPTED);
        long followingCount = followerRepository.countByFollowerIdAndStatus(userId, FollowStatus.ACCEPTED);

        return new ProfileStats(totalMinutesWatchedMovies, totalMinutesWatchedEpisodes, minutesWatchedMoviesLast30Days,
                minutesWatchedEpisodesLast30Days, totalTheaterVisits, genreCountsMovies, genreCountsSeries,
                followersCount, followingCount);
    }

    private List<GenreCountDTO> toGenreCountDtos(List<DiaryEntryRepository.GenreCount> rows) {
        return rows.stream()
                .map(row -> new GenreCountDTO(row.getGenre(), row.getCount()))
                .toList();
    }

    private record ProfileStats(long totalMinutesWatchedMovies, long totalMinutesWatchedEpisodes,
            long minutesWatchedMoviesLast30Days, long minutesWatchedEpisodesLast30Days, long totalTheaterVisits,
            List<GenreCountDTO> genreCountsMovies, List<GenreCountDTO> genreCountsSeries, long followersCount,
            long followingCount) {
        static final ProfileStats EMPTY = new ProfileStats(0L, 0L, 0L, 0L, 0L, List.of(), List.of(), 0L, 0L);
    }
}
