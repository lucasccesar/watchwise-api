package com.watchwise.watchwise_api.top5entry.service.impl;

import com.watchwise.watchwise_api.common.exception.BadRequestException;
import com.watchwise.watchwise_api.common.exception.ConflictException;
import com.watchwise.watchwise_api.common.exception.ForbiddenException;
import com.watchwise.watchwise_api.common.exception.NotFoundException;
import com.watchwise.watchwise_api.common.validation.TmdbPosterPathPolicy;
import com.watchwise.watchwise_api.content.dto.ContentRefCreationDTO;
import com.watchwise.watchwise_api.content.dto.ContentRefDTO;
import com.watchwise.watchwise_api.content.entity.Content;
import com.watchwise.watchwise_api.content.entity.ContentType;
import com.watchwise.watchwise_api.content.repository.ContentRepository;
import com.watchwise.watchwise_api.content.service.ContentService;
import com.watchwise.watchwise_api.contentposter.service.UserContentPosterService;
import com.watchwise.watchwise_api.follower.entity.FollowStatus;
import com.watchwise.watchwise_api.follower.repository.FollowerRepository;
import com.watchwise.watchwise_api.top5entry.dto.Top5EntryCreationDTO;
import com.watchwise.watchwise_api.top5entry.dto.Top5EntryPatchDTO;
import com.watchwise.watchwise_api.top5entry.dto.Top5EntryResponseDTO;
import com.watchwise.watchwise_api.top5entry.dto.Top5ReplaceRequestDTO;
import com.watchwise.watchwise_api.top5entry.entity.Top5Entry;
import com.watchwise.watchwise_api.top5entry.mapper.Top5EntryMapper;
import com.watchwise.watchwise_api.top5entry.repository.Top5EntryRepository;
import com.watchwise.watchwise_api.top5entry.service.Top5EntryReader;
import com.watchwise.watchwise_api.top5entry.service.Top5EntryService;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import com.watchwise.watchwise_api.userblock.service.UserBlockAccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class Top5EntryServiceImpl implements Top5EntryService {

    private final Top5EntryRepository top5EntryRepository;
    private final UserRepository userRepository;
    private final ContentRepository contentRepository;
    private final ContentService contentService;
    private final UserContentPosterService userContentPosterService;
    private final FollowerRepository followerRepository;
    private final Top5EntryMapper top5EntryMapper;
    private final Top5EntryReader top5EntryReader;
    private final UserBlockAccessService userBlockAccessService;

    static final int MAX_ENTRIES = 5;

    @Override
    public List<Top5EntryResponseDTO> getTop5(UUID viewerId, UUID userId, ContentType type) {
        validateType(type);

        User target = userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));

        assertCanViewTop5(viewerId, userId, target);

        return readTop5(userId, type);
    }

    private List<Top5EntryResponseDTO> readTop5(UUID userId, ContentType type) {
        List<Top5EntryResponseDTO> entries = top5EntryReader.read(userId, type);
        Map<UUID, String> customPosterByContentId = loadPostersForOwner(userId, entries.stream()
                .map(Top5EntryResponseDTO::content)
                .filter(java.util.Objects::nonNull)
                .map(ContentRefDTO::id)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .toList());

        return entries.stream()
                .map(entry -> entry.withCustomPosterUrl(entry.content() == null
                        ? null : customPosterByContentId.get(entry.content().id())))
                .toList();
    }

    private void assertCanViewTop5(UUID viewerId, UUID targetUserId, User target) {
        userBlockAccessService.assertContentVisible(viewerId, targetUserId);
        if (Boolean.TRUE.equals(target.getIsProfilePublic()) || viewerId.equals(targetUserId)) {
            return;
        }

        boolean viewerFollowsTarget = followerRepository
                .existsByFollowerIdAndFollowedIdAndStatus(viewerId, targetUserId, FollowStatus.ACCEPTED);

        if (!viewerFollowsTarget) {
            throw new ForbiddenException("This user profile is private");
        }
    }

    @Override
    @Transactional
    public Top5EntryResponseDTO insertEntry(UUID userId, ContentType type, Top5EntryCreationDTO top5EntryCreationDTO) {
        validateType(type);

        ContentRefCreationDTO contentRefCreation = new ContentRefCreationDTO(
                top5EntryCreationDTO.tmdbId(), type, null, null, null, null, null);
        ContentRefDTO contentRef = contentService.getOrCreateReference(contentRefCreation);

        lockUserForTop5Mutation(userId);
        List<Top5Entry> existing = top5EntryRepository.findByUserIdAndTypeOrderByPositionAsc(userId, type);
        int finalPosition = resolvePosition(top5EntryCreationDTO.position(), existing.size());

        shiftUpFrom(existing, finalPosition);

        User user = userRepository.getReferenceById(userId);
        Content content = contentRepository.getReferenceById(contentRef.id());
        LocalDateTime now = LocalDateTime.now();

        Top5Entry newEntry = Top5Entry.builder()
                .user(user)
                .content(content)
                .type(type)
                .position(finalPosition)
                .createdAt(now)
                .updatedAt(now)
                .build();

        try {
            Top5Entry saved = top5EntryRepository.save(newEntry);
            top5EntryRepository.flush();
            String customPosterUrl = top5EntryCreationDTO.customPosterUrl();
            if (customPosterUrl != null) {
                userContentPosterService.upsert(userId, contentRef.id(), customPosterUrl);
            }
            Map<UUID, String> customPosterByContentId = loadPostersForOwner(userId, contentIds(List.of(saved)));
            return enrichTop5EntryResponse(saved, customPosterByContentId.get(contentRef.id()));
        } catch (DataIntegrityViolationException e) {
            throw mapUniqueConstraintViolation(e);
        }
    }

    @Override
    @Transactional
    public List<Top5EntryResponseDTO> replaceEntries(UUID userId, ContentType type, Top5ReplaceRequestDTO request) {
        validateType(type);
        Map<String, String> postersByTmdbId = new LinkedHashMap<>();
        for (Top5ReplaceRequestDTO.Item item : request.items()) {
            String tmdbId = item.tmdbId().trim();
            if (postersByTmdbId.containsKey(tmdbId)) {
                throw new BadRequestException("Top 5 items must have distinct tmdbId values");
            }
            String posterUrl = item.customPosterUrl();
            String posterPath = null;
            if (posterUrl != null) {
                String prefix = Top5ReplaceRequestDTO.POSTER_URL_PREFIX;
                if (!posterUrl.startsWith(prefix + "/")) {
                    throw new BadRequestException("customPosterUrl must be a TMDB w342 poster URL");
                }
                posterPath = posterUrl.substring(prefix.length());
                if (!TmdbPosterPathPolicy.isValid(posterPath)) {
                    throw new BadRequestException("customPosterUrl has an invalid TMDB poster path");
                }
            }
            postersByTmdbId.put(tmdbId, posterPath);
        }

        Map<String, Content> references = contentService.getOrCreateWholeTitleReferences(type, postersByTmdbId.keySet());
        lockUserForTop5Mutation(userId);
        List<String> desiredOrder = List.copyOf(postersByTmdbId.keySet());
        List<Top5Entry> existing = top5EntryRepository.findByUserIdAndTypeWithContentOrderByPositionAsc(userId, type);
        List<String> currentOrder = existing.stream().map(entry -> entry.getContent().getTmdbId()).toList();
        if (!currentOrder.equals(desiredOrder)) {
            top5EntryRepository.deleteAllInBatch(existing);
            User owner = userRepository.getReferenceById(userId);
            LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);
            List<Top5Entry> replacements = new ArrayList<>(desiredOrder.size());
            for (int i = 0; i < desiredOrder.size(); i++) {
                replacements.add(Top5Entry.builder().user(owner).type(type)
                        .content(references.get(desiredOrder.get(i))).position(i + 1)
                        .createdAt(now).updatedAt(now).build());
            }
            top5EntryRepository.saveAllAndFlush(replacements);
        }
        Map<UUID, String> posters = new LinkedHashMap<>();
        postersByTmdbId.forEach((id, path) -> {
            if (path != null) {
                posters.put(references.get(id).getId(), path);
            }
        });
        userContentPosterService.upsertKnownContentPosters(userId, posters);
        return readTop5(userId, type);
    }

    @Override
    @Transactional
    public void removeEntry(UUID userId, ContentType type, UUID top5EntryId) {
        validateType(type);

        lockUserForTop5Mutation(userId);
        Top5Entry entry = findOwnedEntry(userId, type, top5EntryId);

        int removedPosition = entry.getPosition();
        top5EntryRepository.delete(entry);
        top5EntryRepository.flush();

        List<Top5Entry> toShift = top5EntryRepository.findByUserIdAndTypeOrderByPositionAsc(userId, type).stream()
                .filter(remaining -> remaining.getPosition() > removedPosition)
                .toList();

        for (Top5Entry remaining : toShift) {
            remaining.setPosition(remaining.getPosition() - 1);
            top5EntryRepository.save(remaining);
            top5EntryRepository.flush();
        }
    }

    @Override
    @Transactional
    public Top5EntryResponseDTO updateEntry(UUID userId, ContentType type, UUID top5EntryId, Top5EntryPatchDTO top5EntryPatchDTO) {
        validateType(type);

        Top5Entry entry = findOwnedEntry(userId, type, top5EntryId);

        String customPosterUrl = top5EntryPatchDTO.customPosterUrl();
        if (customPosterUrl != null) {
            userContentPosterService.upsert(userId, entry.getContent().getId(), customPosterUrl);
        }

        Map<UUID, String> customPosterByContentId = loadPostersForOwner(userId, contentIds(List.of(entry)));
        return enrichTop5EntryResponse(entry, customPosterByContentId.get(entry.getContent().getId()));
    }

    private Top5EntryResponseDTO enrichTop5EntryResponse(Top5Entry entry, String customPosterUrl) {
        return enrichTop5EntryResponse(entry, customPosterUrl, null);
    }

    private Top5EntryResponseDTO enrichTop5EntryResponse(Top5Entry entry, String customPosterUrl, Integer score) {
        return top5EntryMapper.top5EntryToResponseDto(entry)
                .withCustomPosterUrl(customPosterUrl)
                .withScore(score);
    }

    private List<UUID> contentIds(List<Top5Entry> entries) {
        List<UUID> contentIds = entries.stream()
                .map(Top5Entry::getContent)
                .filter(java.util.Objects::nonNull)
                .map(Content::getId)
                .distinct()
                .toList();
        return contentIds;
    }

    private Map<UUID, String> loadPostersForOwner(UUID ownerId, List<UUID> contentIds) {
        return contentIds.isEmpty()
                ? Map.of()
                : userContentPosterService.findByUserAndContentIds(ownerId, contentIds);
    }

    private Top5Entry findOwnedEntry(UUID userId, ContentType type, UUID top5EntryId) {
        Top5Entry entry = top5EntryRepository.findById(top5EntryId)
                .orElseThrow(() -> new NotFoundException("Top 5 entry not found"));

        if (!entry.getUser().getId().equals(userId) || entry.getType() != type) {
            throw new NotFoundException("Top 5 entry not found");
        }

        return entry;
    }

    private void lockUserForTop5Mutation(UUID userId) {
        userRepository.findByIdForListCreation(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
    }

    private int resolvePosition(Integer requestedPosition, int currentCount) {
        if (requestedPosition == null) {
            if (currentCount >= MAX_ENTRIES) {
                throw new BadRequestException("position is required when top 5 already has " + MAX_ENTRIES + " entries");
            }
            return currentCount + 1;
        }
        if (requestedPosition > currentCount + 1) {
            throw new BadRequestException("position cannot be greater than " + (currentCount + 1) + ", the next available position");
        }
        return requestedPosition;
    }

    private void shiftUpFrom(List<Top5Entry> existing, int fromPosition) {
        List<Top5Entry> toShift = existing.stream()
                .filter(entry -> entry.getPosition() >= fromPosition)
                .sorted(Comparator.comparing(Top5Entry::getPosition).reversed())
                .toList();

        for (Top5Entry entry : toShift) {
            if (entry.getPosition() == MAX_ENTRIES) {
                top5EntryRepository.delete(entry);
            } else {
                entry.setPosition(entry.getPosition() + 1);
                top5EntryRepository.save(entry);
            }
            top5EntryRepository.flush();
        }
    }

    private ConflictException mapUniqueConstraintViolation(DataIntegrityViolationException e) {
        String constraintName = extractConstraintName(e);

        if ("uq_top5_entries_user_id_type_content_id".equals(constraintName)) {
            return new ConflictException("This content is already in your top 5");
        }
        if ("uq_top5_entries_user_id_type_position".equals(constraintName)) {
            return new ConflictException("This position is already taken");
        }
        return new ConflictException("Unable to insert this content into your top 5");
    }

    private String extractConstraintName(DataIntegrityViolationException e) {
        Throwable cause = e.getCause();
        if (cause instanceof org.hibernate.exception.ConstraintViolationException cve) {
            return cve.getConstraintName();
        }
        return null;
    }

    private void validateType(ContentType type) {
        if (type != ContentType.MOVIE && type != ContentType.SERIES) {
            throw new BadRequestException("type must be MOVIE or SERIES");
        }
    }
}
