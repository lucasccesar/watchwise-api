package com.watchwise.watchwise_api.auth.service.impl;

import com.watchwise.watchwise_api.auth.dto.RefreshedTokens;
import com.watchwise.watchwise_api.user.dto.SessionIdentityDTO;
import com.watchwise.watchwise_api.auth.entity.RefreshToken;
import com.watchwise.watchwise_api.auth.repository.RefreshTokenRepository;
import com.watchwise.watchwise_api.auth.service.RefreshTokenService;
import com.watchwise.watchwise_api.common.exception.UnauthorizedException;
import com.watchwise.watchwise_api.common.security.JwtService;
import com.watchwise.watchwise_api.common.security.TokenType;
import com.watchwise.watchwise_api.common.transaction.AdvisoryLock;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class RefreshTokenServiceImpl implements RefreshTokenService {

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenServiceImpl.class);

    private final RefreshTokenRepository refreshTokenRepository;
    private final UserRepository userRepository;
    private final JwtService jwtService;
    private final PlatformTransactionManager transactionManager;
    private final AdvisoryLock advisoryLock;

    @Override
    public String issueRefreshToken(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UnauthorizedException("Invalid refresh token"));
        return issueRefreshToken(userId, user.getAuthVersion());
    }

    @Override
    public String issueRefreshToken(UUID userId, long authVersion) {
        return issueRefreshToken(userId, authVersion, false);
    }

    @Override
    public String issueRefreshToken(UUID userId, long authVersion, boolean rememberMe) {
        return issueForSession(userId, authVersion, rememberMe, UUID.randomUUID());
    }

    private String issueForSession(UUID userId, long authVersion, boolean rememberMe, UUID sessionId) {
        String token = jwtService.generateToken(userId, authVersion, TokenType.REFRESH, rememberMe, sessionId);
        UUID jti = jwtService.extractJti(token);

        RefreshToken refreshToken = RefreshToken.builder()
                .id(jti)
                .sessionId(sessionId)
                .user(userRepository.getReferenceById(userId))
                .expiresAt(toLocalDateTime(jwtService.extractExpiration(token)))
                .createdAt(LocalDateTime.now())
                .build();

        refreshTokenRepository.save(refreshToken);

        return token;
    }

    @Override
    @Transactional
    public RefreshedTokens rotateRefreshToken(String rawRefreshToken) {
        if (!StringUtils.hasText(rawRefreshToken) || !jwtService.isTokenValid(rawRefreshToken, TokenType.REFRESH)) {
            throw new UnauthorizedException("Invalid refresh token");
        }

        UUID jti = jwtService.extractJti(rawRefreshToken);
        UUID sessionId = lockSession(rawRefreshToken, jti);
        RefreshToken storedToken = refreshTokenRepository.findById(jti)
                .orElseThrow(() -> new UnauthorizedException("Invalid refresh token"));

        User user = storedToken.getUser();
        long authVersion = jwtService.extractAuthVersion(rawRefreshToken);
        if (authVersion != user.getAuthVersion()) {
            throw new UnauthorizedException("Invalid refresh token");
        }
        if (storedToken.isSessionClosed()) {
            throw new UnauthorizedException("Invalid refresh token");
        }

        if (Boolean.TRUE.equals(storedToken.getRevoked())) {
            invalidateReplayedVersion(user.getId(), authVersion);
            throw new UnauthorizedException("Invalid refresh token");
        }

        storedToken.setRevoked(true);
        try {
            refreshTokenRepository.saveAndFlush(storedToken);
        } catch (ObjectOptimisticLockingFailureException e) {
            invalidateReplayedVersion(user.getId(), authVersion);
            throw new UnauthorizedException("Invalid refresh token");
        }

        String newAccessToken = jwtService.generateToken(user.getId(), user.getAuthVersion(), TokenType.ACCESS, false, sessionId);
        boolean rememberMe = jwtService.extractRememberMe(rawRefreshToken);
        String newRefreshToken = issueForSession(user.getId(), user.getAuthVersion(), rememberMe, sessionId);

        return new RefreshedTokens(newAccessToken, newRefreshToken, rememberMe, SessionIdentityDTO.from(user));
    }

    @Override
    @Transactional
    public void revokeRefreshToken(String rawRefreshToken) {
        if (!StringUtils.hasText(rawRefreshToken) || !jwtService.isTokenValid(rawRefreshToken, TokenType.REFRESH)) {
            return;
        }

        UUID sessionId = lockSession(rawRefreshToken, jwtService.extractJti(rawRefreshToken));
        refreshTokenRepository.closeSession(sessionId);
    }

    @Override
    @Transactional
    public void revokeAccessSession(String rawAccessToken) {
        if (!StringUtils.hasText(rawAccessToken) || !jwtService.isTokenValid(rawAccessToken, TokenType.ACCESS)) {
            return;
        }
        UUID sessionId = jwtService.extractSessionId(rawAccessToken);
        if (sessionId != null) {
            lockSession(sessionId);
            refreshTokenRepository.closeSession(sessionId);
        }
    }

    private UUID lockSession(String token, UUID tokenId) {
        UUID sessionId = jwtService.extractSessionId(token);
        if (sessionId == null) {
            sessionId = tokenId;
        }
        lockSession(sessionId);
        return sessionId;
    }

    private void lockSession(UUID sessionId) {
        advisoryLock.lock("refresh-session:" + sessionId);
    }

    @Override
    public void invalidateAllSessions(UUID userId) {
        executeInRequiresNewTransaction(() ->
                userRepository.markSessionsInvalidatedAt(userId, LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS)));
        revokeAllRefreshTokens(userId);
    }

    @Override
    public void revokeAllRefreshTokens(UUID userId) {
        try {
            executeInRequiresNewTransaction(() -> refreshTokenRepository.revokeAllByUserId(userId));
        } catch (DataAccessException | TransactionException exception) {
            log.warn("Could not physically revoke refresh tokens for user {} after session invalidation; "
                    + "auth-version checks remain active", userId, exception);
        }
    }

    private void invalidateReplayedVersion(UUID userId, long expectedVersion) {
        executeInRequiresNewTransaction(() -> userRepository.markSessionsInvalidatedAtIfVersion(
                userId, LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS), expectedVersion));
    }

    private void executeInRequiresNewTransaction(Runnable operation) {
        TransactionTemplate requiresNewTransaction = new TransactionTemplate(transactionManager);
        requiresNewTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        requiresNewTransaction.executeWithoutResult(status -> operation.run());
    }

    @Override
    @Transactional
    public int cleanupExpiredTokens() {
        return refreshTokenRepository.deleteExpired(LocalDateTime.now());
    }

    private LocalDateTime toLocalDateTime(java.util.Date date) {
        return LocalDateTime.ofInstant(date.toInstant(), ZoneId.systemDefault());
    }
}
