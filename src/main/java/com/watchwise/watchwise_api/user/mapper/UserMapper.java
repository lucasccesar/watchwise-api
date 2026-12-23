package com.watchwise.watchwise_api.user.mapper;

import com.watchwise.watchwise_api.common.dto.GenreCountDTO;
import com.watchwise.watchwise_api.user.dto.PostUserDTO;
import com.watchwise.watchwise_api.user.dto.PublicUserDTO;
import com.watchwise.watchwise_api.user.dto.PublicUserProfileDTO;
import com.watchwise.watchwise_api.user.dto.UserPreviewDTO;
import com.watchwise.watchwise_api.user.dto.UserResponseDTO;
import com.watchwise.watchwise_api.user.entity.User;
import org.mapstruct.*;

import java.util.List;

@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface UserMapper {

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "role", ignore = true)
    @Mapping(target = "pendingEmail", ignore = true)
    @Mapping(target = "password", ignore = true)
    @Mapping(target = "isEmailVerified", ignore = true)
    @Mapping(target = "emailConfirmationTokenHash", ignore = true)
    @Mapping(target = "emailConfirmationExpiresAt", ignore = true)
    @Mapping(target = "passwordResetTokenHash", ignore = true)
    @Mapping(target = "passwordResetExpiresAt", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "sessionsInvalidatedAt", ignore = true)
    @Mapping(target = "authVersion", ignore = true)
    @Mapping(target = "preferredLanguage", ignore = true)
    @Mapping(target = "preferredRegion", ignore = true)
    User postUserDtoToUser(PostUserDTO postUserDTO);

    UserResponseDTO userToUserResponseDto(User user, long totalMinutesWatchedMovies, long totalMinutesWatchedEpisodes,
            long minutesWatchedMoviesLast30Days, long minutesWatchedEpisodesLast30Days, long totalTheaterVisits,
            List<GenreCountDTO> genreCountsMovies, List<GenreCountDTO> genreCountsSeries, long followersCount,
            long followingCount);

    @Mapping(target = "viewerFollowStatus", ignore = true)
    @Mapping(target = "withViewerFollowStatus", ignore = true)
    UserPreviewDTO userToUserPreviewDto(User user);

    @Mapping(target = "viewerFollowStatus", ignore = true)
    @Mapping(target = "withViewerFollowStatus", ignore = true)
    PublicUserDTO userToPublicUserDto(User user);

    @Mapping(target = "viewerRelation", ignore = true)
    @Mapping(target = "blockRelationship", ignore = true)
    @Mapping(target = "isContentRestrictedByBlock", ignore = true)
    PublicUserProfileDTO userToPublicUserProfileDto(User user, long totalMinutesWatchedMovies,
            long totalMinutesWatchedEpisodes, long minutesWatchedMoviesLast30Days,
            long minutesWatchedEpisodesLast30Days, long totalTheaterVisits, List<GenreCountDTO> genreCountsMovies,
            List<GenreCountDTO> genreCountsSeries, long followersCount, long followingCount);

    @AfterMapping
    default void applyDefaults(@MappingTarget User.UserBuilder builder, PostUserDTO dto) {
        if (dto.isProfilePublic() == null) {
            builder.isProfilePublic(true);
        }
    }


}
