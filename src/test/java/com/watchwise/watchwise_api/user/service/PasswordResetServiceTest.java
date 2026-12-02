
package com.watchwise.watchwise_api.user.service;

import com.watchwise.watchwise_api.common.exception.BadRequestException;
import com.watchwise.watchwise_api.common.security.RequestThrottler;
import com.watchwise.watchwise_api.user.entity.User;
import com.watchwise.watchwise_api.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PasswordResetServiceTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-30T12:30:00.700Z"), ZoneOffset.UTC);
    private final UserRepository users = mock(UserRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<EmailConfirmationSender> sender = mock(ObjectProvider.class);
    private final PasswordResetService service =
            new PasswordResetService(users, encoder, sender, mock(RequestThrottler.class), clock);

    @Test
    void validResetConsumesCodeAndIncrementsCredentialVersionInTheSameWrite() {
        User user = User.builder().password("previous-hash").authVersion(9)
                .passwordResetExpiresAt(LocalDateTime.now(clock).plusMinutes(1))
                .passwordResetTokenHash("hash").build();
        when(users.findByPasswordResetTokenHashForUpdate(anyString())).thenReturn(Optional.of(user), Optional.empty());
        when(encoder.encode("SyntheticPass1")).thenReturn("new-hash");

        service.resetPassword("synthetic-code", "SyntheticPass1");

        assertThat(user.getPassword()).isEqualTo("new-hash");
        assertThat(user.getAuthVersion()).isEqualTo(10);
        assertThat(user.getPasswordResetTokenHash()).isNull();
        assertThat(user.getPasswordResetExpiresAt()).isNull();
        assertThat(user.getSessionsInvalidatedAt()).isEqualTo(LocalDateTime.of(2026, 11, 30, 12, 30));
        assertThatThrownBy(() -> service.resetPassword("synthetic-code", "SyntheticPass1"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void expiryAtTheCurrentInstantDoesNotChangeThePasswordOrCredentialVersion() {
        User user = User.builder().password("previous-hash").authVersion(9)
                .passwordResetExpiresAt(LocalDateTime.now(clock))
                .passwordResetTokenHash("hash").build();
        when(users.findByPasswordResetTokenHashForUpdate(anyString())).thenReturn(Optional.of(user));

        assertThatThrownBy(() -> service.resetPassword("synthetic-code", "SyntheticPass1"))
                .isInstanceOf(BadRequestException.class);
        assertThat(user.getAuthVersion()).isEqualTo(9);
        assertThat(user.getPassword()).isEqualTo("previous-hash");
        verifyNoInteractions(encoder, sender);
    }
}
