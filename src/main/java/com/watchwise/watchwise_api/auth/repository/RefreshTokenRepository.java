package com.watchwise.watchwise_api.auth.repository;

import com.watchwise.watchwise_api.auth.entity.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.UUID;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    @Modifying
    @Query("update RefreshToken t set t.revoked = true where t.user.id = :userId and t.revoked = false")
    void revokeAllByUserId(@Param("userId") UUID userId);

    @Modifying
    @Query("""
            update RefreshToken t set t.sessionId = :sessionId, t.revoked = true,
                t.sessionClosed = true, t.version = t.version + 1
            where (t.sessionId = :sessionId or (t.sessionId is null and t.id = :sessionId))
                and t.sessionClosed = false
            """)
    void closeSession(@Param("sessionId") UUID sessionId);

    @Modifying
    @Query("delete from RefreshToken t where t.expiresAt < :now")
    int deleteExpired(@Param("now") LocalDateTime now);
}
