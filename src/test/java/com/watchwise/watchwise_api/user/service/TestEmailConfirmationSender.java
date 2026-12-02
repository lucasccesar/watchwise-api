package com.watchwise.watchwise_api.user.service;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ConcurrentHashMap;

/** Local-only provider for integration tests; it records tokens and performs no network I/O. */
@Component
public class TestEmailConfirmationSender implements EmailConfirmationSender {

    private final Map<String, String> tokensByEmail = new ConcurrentHashMap<>();

    private final AtomicBoolean failBeforeAccept = new AtomicBoolean();
    private final AtomicBoolean loseAcknowledgment = new AtomicBoolean();

    public void failNextBeforeAccept() {
        failBeforeAccept.set(true);
    }

    public void loseNextAcknowledgment() {
        loseAcknowledgment.set(true);
    }

    @Override
    public void sendConfirmation(String email, String rawToken) throws IOException {
        if (failBeforeAccept.getAndSet(false)) {
            throw new IOException("Simulated rejection before acceptance");
        }
        tokensByEmail.put(email.toLowerCase(java.util.Locale.ROOT), rawToken);
        if (loseAcknowledgment.getAndSet(false)) {
            throw new IOException("Simulated loss of acknowledgment after acceptance");
        }
    }

    public String tokenFor(String email) {
        String token = tokensByEmail.get(email.toLowerCase(java.util.Locale.ROOT));
        if (token == null) {
            throw new IllegalStateException("No email confirmation token was recorded for the test address");
        }
        return token;
    }

    public void clear() {
        tokensByEmail.clear();
        failBeforeAccept.set(false);
        loseAcknowledgment.set(false);
    }
}
