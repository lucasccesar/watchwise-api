package com.watchwise.watchwise_api.common.idempotency;

import com.watchwise.watchwise_api.common.exception.BadRequestException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

@Service
@RequiredArgsConstructor
public class IdempotentPublication {
    private final UserActionExecutor actions;
    private final ObjectMapper mapper;

    @Transactional
    public <T> T publish(UUID actor, UserActionOperation operation, String key, Object request,
                         Class<T> responseType, Supplier<T> create, Function<T, UUID> resourceId) {
        if (key.isBlank() || key.length() > 128) {
            throw new BadRequestException("Idempotency-Key must contain between 1 and 128 characters");
        }
        var receipt = actions.execute(actor, operation, key, requestHash(request), () -> {
            T response = create.get();
            return new UserActionExecutor.ActionResult(List.of(resourceId.apply(response)), 0,
                    mapper.writeValueAsString(response));
        });
        return mapper.readValue(receipt.responseJson(), responseType);
    }

    private String requestHash(Object request) {
        try {
            byte[] json = mapper.writeValueAsBytes(request);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
