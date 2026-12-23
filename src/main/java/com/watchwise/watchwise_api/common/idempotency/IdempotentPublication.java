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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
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
        return record(actor, operation, key, request, responseType, create,
                response -> List.of(resourceId.apply(response)), ignored -> { });
    }

    @Transactional
    public <T> T publishWithReplayCheck(UUID actor, UserActionOperation operation, String key, Object request,
            Class<T> responseType, Supplier<T> create, Function<T, UUID> resourceId, Consumer<T> authorizeReplay) {
        return record(actor, operation, key, request, responseType, create,
                response -> List.of(resourceId.apply(response)), authorizeReplay);
    }

    @Transactional
    public <T> List<T> publishBatch(UUID actor, UserActionOperation operation, String key, Object request,
            Class<T[]> responseType, Supplier<T[]> create, Function<T, UUID> resourceId, Runnable authorizeReplay) {
        T[] result = record(actor, operation, key, request, responseType, create,
                response -> java.util.Arrays.stream(response).map(resourceId).toList(),
                ignored -> authorizeReplay.run());
        return List.of(result);
    }

    private <T> T record(UUID actor, UserActionOperation operation, String key, Object request,
            Class<T> responseType, Supplier<T> create, Function<T, List<UUID>> ids, Consumer<T> authorizeReplay) {
        if (key.isBlank() || key.length() > 128) {
            throw new BadRequestException("Idempotency-Key must contain between 1 and 128 characters");
        }
        AtomicBoolean created = new AtomicBoolean();
        var receipt = actions.execute(actor, operation, key, requestHash(request), () -> {
            T response = create.get();
            created.set(true);
            return new UserActionExecutor.ActionResult(ids.apply(response), 0,
                    mapper.writeValueAsString(response));
        });
        T response = mapper.readValue(receipt.responseJson(), responseType);
        if (!created.get()) {
            authorizeReplay.accept(response);
        }
        return response;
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
