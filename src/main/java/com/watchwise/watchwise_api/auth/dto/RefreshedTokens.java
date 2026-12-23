package com.watchwise.watchwise_api.auth.dto;

import com.watchwise.watchwise_api.user.dto.SessionIdentityDTO;

public record RefreshedTokens(String accessToken, String refreshToken, boolean rememberMe, SessionIdentityDTO session) {

    public RefreshedTokens(String accessToken, String refreshToken, boolean rememberMe) {
        this(accessToken, refreshToken, rememberMe, null);
    }

    public RefreshedTokens(String accessToken, String refreshToken) {
        this(accessToken, refreshToken, false);
    }
}
