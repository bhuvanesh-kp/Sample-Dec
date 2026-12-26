package com.system.distributed.api.service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import com.system.distributed.api.error.ApiException;
import com.system.distributed.common.model.Execution;

/**
 * Opaque keyset cursor for execution pages: base64url of {@code <scheduled_at ISO>|<execution_id>}.
 */
public record ExecutionCursor(Instant scheduledAt, UUID executionId) {

    public static ExecutionCursor after(Execution last) {
        return new ExecutionCursor(last.scheduledAt(), last.executionId());
    }

    public String encode() {
        String raw = scheduledAt + "|" + executionId;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    public static ExecutionCursor decode(String token) {
        try {
            String raw = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8);
            int sep = raw.indexOf('|');
            if (sep < 0) {
                throw new IllegalArgumentException("missing separator");
            }
            return new ExecutionCursor(Instant.parse(raw.substring(0, sep)), UUID.fromString(raw.substring(sep + 1)));
        } catch (RuntimeException e) {
            throw ApiException.badRequest("invalid cursor");
        }
    }
}
