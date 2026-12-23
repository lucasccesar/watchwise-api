package com.watchwise.watchwise_api.pick.repository;

import com.watchwise.watchwise_api.pick.entity.Pick;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PickRepository extends JpaRepository<Pick, UUID> {
    String COUNT_VISIBLE_BY_USER = """
            select count(pick) from Pick pick
            where pick.user.id = :userId
              and (pick.picksTemplate.creator is null or not exists (select b.id from UserBlock b where
                    (b.blocker.id = :viewerId and b.blocked.id = pick.picksTemplate.creator.id) or
                    (b.blocker.id = pick.picksTemplate.creator.id and b.blocked.id = :viewerId)))
            """;

    @Query("select pick from Pick pick join fetch pick.picksTemplate where pick.id in :ids")
    List<Pick> findByIdInWithPicksTemplate(@Param("ids") Collection<UUID> ids);

    @Query(value = """
            select pick from Pick pick
            join fetch pick.user
            join fetch pick.picksTemplate template
            left join fetch template.creator
            where pick.user.id = :userId
              and (template.creator is null or not exists (select b.id from UserBlock b where
                    (b.blocker.id = :viewerId and b.blocked.id = template.creator.id) or
                    (b.blocker.id = template.creator.id and b.blocked.id = :viewerId)))
            order by pick.createdAt desc, pick.id desc
            """,
            countQuery = COUNT_VISIBLE_BY_USER)
    Page<Pick> findVisibleByUserId(@Param("viewerId") UUID viewerId, @Param("userId") UUID userId, Pageable pageable);

    @Query(value = """
            select new com.watchwise.watchwise_api.pick.repository.PickListRow(
                pick.id, template.id, template.name, template.coverImage,
                creator.username, creator.name, creator.profilePicture,
                pick.visibility, pick.createdAt, pick.likesCount)
            from Pick pick
            join pick.picksTemplate template
            left join template.creator creator
            where pick.user.id = :userId
              and (template.creator is null or not exists (select b.id from UserBlock b where
                    (b.blocker.id = :userId and b.blocked.id = template.creator.id) or
                    (b.blocker.id = template.creator.id and b.blocked.id = :userId)))
            order by pick.createdAt desc, pick.id desc
            """,
            countQuery = """
                    select count(pick) from Pick pick
                    where pick.user.id = :userId
                      and (pick.picksTemplate.creator is null or not exists (select b.id from UserBlock b where
                            (b.blocker.id = :userId and b.blocked.id = pick.picksTemplate.creator.id) or
                            (b.blocker.id = pick.picksTemplate.creator.id and b.blocked.id = :userId)))
                    """)
    Page<PickListRow> findMyPickList(@Param("userId") UUID userId, Pageable pageable);

    @Transactional(readOnly = true)
    @Query(COUNT_VISIBLE_BY_USER)
    long countVisibleByUserId(@Param("viewerId") UUID viewerId, @Param("userId") UUID userId);

    @Query("select pick.picksTemplate.id from Pick pick where pick.id = :id and pick.user.id = :userId")
    Optional<UUID> findOwnedTemplateId(@Param("id") UUID id, @Param("userId") UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select pick from Pick pick where pick.id = :id")
    Optional<Pick> findByIdForUpdate(@Param("id") UUID id);

    @Query("""
            select pick from Pick pick
            join fetch pick.user
            join fetch pick.picksTemplate template
            where pick.user.id in :followedUserIds
              and not exists (select b.id from UserBlock b where
                    (b.blocker.id = :viewerId and b.blocked.id = pick.user.id) or
                    (b.blocker.id = pick.user.id and b.blocked.id = :viewerId))
              and (template.creator is null or not exists (select b.id from UserBlock b where
                    (b.blocker.id = :viewerId and b.blocked.id = template.creator.id) or
                    (b.blocker.id = template.creator.id and b.blocked.id = :viewerId)))
              and (
                  pick.visibility = com.watchwise.watchwise_api.pick.entity.PickVisibility.PUBLIC
                  or (pick.visibility = com.watchwise.watchwise_api.pick.entity.PickVisibility.FOLLOWERS and exists (
                      select follower.id from Follower follower
                      where follower.follower.id = :viewerId
                        and follower.followed.id = pick.user.id
                        and follower.status = com.watchwise.watchwise_api.follower.entity.FollowStatus.ACCEPTED
                  ))
              )
              and (
                  cast(:cursorCreatedAt as timestamp) is null
                  or pick.createdAt < :cursorCreatedAt
                  or (pick.createdAt = :cursorCreatedAt and :cursorId is not null and pick.id < :cursorId)
              )
            order by pick.createdAt desc, pick.id desc
            """)
    List<Pick> findFeedCandidates(
            @Param("followedUserIds") Collection<UUID> followedUserIds,
            @Param("viewerId") UUID viewerId,
            @Param("cursorCreatedAt") LocalDateTime cursorCreatedAt,
            @Param("cursorId") UUID cursorId,
            Pageable pageable);

    @Query(value = """
            select pick from Pick pick
            join fetch pick.user
            join fetch pick.picksTemplate template
            left join fetch template.creator
            where pick.user.id = :userId
              and pick.picksTemplate.id = :templateId
            order by pick.createdAt desc, pick.id desc
            """,
            countQuery = """
                    select count(pick) from Pick pick
                    where pick.user.id = :userId
                      and pick.picksTemplate.id = :templateId
                    """)
    Page<Pick> findByUserIdAndPicksTemplateIdOrderByCreatedAtDescIdDesc(
            @Param("userId") UUID userId, @Param("templateId") UUID templateId, Pageable pageable);
    List<Pick> findByUserIdAndPicksTemplateIdInOrderByCreatedAtDescIdDesc(UUID userId, Collection<UUID> templateIds);

    @Query("select pick.picksTemplate.id as templateId, count(pick) as count from Pick pick "
            + "where pick.user.id = :userId and pick.picksTemplate.id in :templateIds group by pick.picksTemplate.id")
    List<OwnPickCount> countByUserIdAndTemplateIds(@Param("userId") UUID userId,
            @Param("templateIds") Collection<UUID> templateIds);

    @Query(value = "select ranked.picks_template_id as templateId, ranked.id as pickId "
            + "from (select p.id, p.picks_template_id, row_number() over "
            + "(partition by p.picks_template_id order by p.created_at desc, p.id desc) as row_number "
            + "from picks p where p.user_id = :userId and p.picks_template_id in (:templateIds)) ranked "
            + "where ranked.row_number = 1", nativeQuery = true)
    List<LatestOwnPick> findLatestByUserIdAndTemplateIds(@Param("userId") UUID userId,
            @Param("templateIds") Collection<UUID> templateIds);

    interface OwnPickCount {
        UUID getTemplateId();
        long getCount();
    }

    interface LatestOwnPick {
        UUID getTemplateId();
        UUID getPickId();
    }

    @Query("select pick.picksTemplate.id as templateId, count(pick) as count from Pick pick "
            + "where pick.picksTemplate.id in :templateIds and (pick.user.id = :viewerId "
            + "or pick.visibility = com.watchwise.watchwise_api.pick.entity.PickVisibility.PUBLIC "
            + "or (pick.visibility = com.watchwise.watchwise_api.pick.entity.PickVisibility.FOLLOWERS and exists "
            + "(select 1 from Follower follower where follower.follower.id = :viewerId "
            + "and follower.followed.id = pick.user.id and follower.status = com.watchwise.watchwise_api.follower.entity.FollowStatus.ACCEPTED))) "
            + "and not exists (select b.id from UserBlock b where "
            + "(b.blocker.id = :viewerId and b.blocked.id = pick.user.id) or "
            + "(b.blocker.id = pick.user.id and b.blocked.id = :viewerId)) "
            + "group by pick.picksTemplate.id")
    List<VisiblePickCount> countVisibleByTemplateIds(@Param("viewerId") UUID viewerId,
            @Param("templateIds") Collection<UUID> templateIds);

    interface VisiblePickCount {
        UUID getTemplateId();
        long getCount();
    }

    @Query("""
            select pick from Pick pick
            join fetch pick.user
            join fetch pick.picksTemplate template
            left join fetch template.creator
            where pick.id = :id
            """)
    Optional<Pick> findByIdWithUserAndTemplateAndCreator(@Param("id") UUID id);

    @EntityGraph(attributePaths = {"user", "picksTemplate", "picksTemplate.creator"})
    @Query("""
            select pick from Pick pick where pick.user.id = :ownerId
              and (:templateId is null or pick.picksTemplate.id = :templateId)
              and not exists (select b.id from UserBlock b where
                    (b.blocker.id = :viewerId and b.blocked.id = pick.user.id) or
                    (b.blocker.id = pick.user.id and b.blocked.id = :viewerId))
              and (pick.picksTemplate.creator is null or not exists (select b.id from UserBlock b where
                    (b.blocker.id = :viewerId and b.blocked.id = pick.picksTemplate.creator.id) or
                    (b.blocker.id = pick.picksTemplate.creator.id and b.blocked.id = :viewerId)))
              and (pick.user.id = :viewerId
                or pick.visibility = com.watchwise.watchwise_api.pick.entity.PickVisibility.PUBLIC
                or (pick.visibility = com.watchwise.watchwise_api.pick.entity.PickVisibility.FOLLOWERS and exists
                    (select 1 from Follower follower where follower.follower.id = :viewerId and follower.followed.id = pick.user.id
                     and follower.status = com.watchwise.watchwise_api.follower.entity.FollowStatus.ACCEPTED)))
            """)
    Page<Pick> findVisibleByOwner(@Param("viewerId") UUID viewerId, @Param("ownerId") UUID ownerId, @Param("templateId") UUID templateId, Pageable pageable);

    @Query(value = """
            select pick from Pick pick
            join fetch pick.user
            join fetch pick.picksTemplate template
            left join fetch template.creator
            where pick.picksTemplate.id = :templateId
              and not exists (select b.id from UserBlock b where
                    (b.blocker.id = :viewerId and b.blocked.id = pick.user.id) or
                    (b.blocker.id = pick.user.id and b.blocked.id = :viewerId))
              and (pick.user.id = :viewerId
                or pick.visibility = com.watchwise.watchwise_api.pick.entity.PickVisibility.PUBLIC
                or (pick.visibility = com.watchwise.watchwise_api.pick.entity.PickVisibility.FOLLOWERS and exists
                    (select 1 from Follower follower where follower.follower.id = :viewerId and follower.followed.id = pick.user.id
                     and follower.status = com.watchwise.watchwise_api.follower.entity.FollowStatus.ACCEPTED)))
            order by pick.createdAt desc, pick.id desc
            """,
            countQuery = """
                    select count(pick) from Pick pick
                    where pick.picksTemplate.id = :templateId
                      and not exists (select b.id from UserBlock b where
                            (b.blocker.id = :viewerId and b.blocked.id = pick.user.id) or
                            (b.blocker.id = pick.user.id and b.blocked.id = :viewerId))
                      and (pick.user.id = :viewerId
                        or pick.visibility = com.watchwise.watchwise_api.pick.entity.PickVisibility.PUBLIC
                        or (pick.visibility = com.watchwise.watchwise_api.pick.entity.PickVisibility.FOLLOWERS and exists
                            (select 1 from Follower follower where follower.follower.id = :viewerId and follower.followed.id = pick.user.id
                             and follower.status = com.watchwise.watchwise_api.follower.entity.FollowStatus.ACCEPTED)))
                    """)
    Page<Pick> findVisibleByTemplateRecent(@Param("viewerId") UUID viewerId,
                                           @Param("templateId") UUID templateId,
                                           Pageable pageable);

    @Query(value = """
            select pick from Pick pick
            join fetch pick.user
            join fetch pick.picksTemplate template
            left join fetch template.creator
            where pick.picksTemplate.id = :templateId
              and not exists (select b.id from UserBlock b where
                    (b.blocker.id = :viewerId and b.blocked.id = pick.user.id) or
                    (b.blocker.id = pick.user.id and b.blocked.id = :viewerId))
              and (pick.user.id = :viewerId
                or pick.visibility = com.watchwise.watchwise_api.pick.entity.PickVisibility.PUBLIC
                or (pick.visibility = com.watchwise.watchwise_api.pick.entity.PickVisibility.FOLLOWERS and exists
                    (select 1 from Follower follower where follower.follower.id = :viewerId and follower.followed.id = pick.user.id
                     and follower.status = com.watchwise.watchwise_api.follower.entity.FollowStatus.ACCEPTED)))
            order by pick.likesCount desc, pick.createdAt desc, pick.id desc
            """,
            countQuery = """
                    select count(pick) from Pick pick
                    where pick.picksTemplate.id = :templateId
                      and not exists (select b.id from UserBlock b where
                            (b.blocker.id = :viewerId and b.blocked.id = pick.user.id) or
                            (b.blocker.id = pick.user.id and b.blocked.id = :viewerId))
                      and (pick.user.id = :viewerId
                        or pick.visibility = com.watchwise.watchwise_api.pick.entity.PickVisibility.PUBLIC
                        or (pick.visibility = com.watchwise.watchwise_api.pick.entity.PickVisibility.FOLLOWERS and exists
                            (select 1 from Follower follower where follower.follower.id = :viewerId and follower.followed.id = pick.user.id
                             and follower.status = com.watchwise.watchwise_api.follower.entity.FollowStatus.ACCEPTED)))
                    """)
    Page<Pick> findVisibleByTemplatePopular(@Param("viewerId") UUID viewerId,
                                            @Param("templateId") UUID templateId,
                                            Pageable pageable);

    boolean existsByPicksTemplateId(UUID picksTemplateId);
}
