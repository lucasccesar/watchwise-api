package com.watchwise.watchwise_api.auth.service;

import com.watchwise.watchwise_api.auth.dto.RefreshedTokens;

import java.util.UUID;

public interface RefreshTokenService {

    String issueRefreshToken(UUID userId);

    String issueRefreshToken(UUID userId, long authVersion);

    String issueRefreshToken(UUID userId, long authVersion, boolean rememberMe);

    RefreshedTokens rotateRefreshToken(String rawRefreshToken);

    void revokeRefreshToken(String rawRefreshToken);

    void revokeAccessSession(String rawAccessToken);

    void invalidateAllSessions(UUID userId);

    void revokeAllRefreshTokens(UUID userId);

    int cleanupExpiredTokens();

}
