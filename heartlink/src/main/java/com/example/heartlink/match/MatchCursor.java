package com.example.heartlink.match;

import com.example.heartlink.common.error.ApiException;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Base64;

record MatchCursor(Instant createdAt, long id) {
    private static final Instant MIN_TIMESTAMP = Instant.parse("-4712-01-01T00:00:00Z");
    private static final Instant MAX_TIMESTAMP_EXCLUSIVE = Instant.parse("+294276-01-01T00:00:00Z");

    static String encode(Long userId, Instant createdAt, Long id) {
        String value = "m1|" + userId + "|" + createdAt + "|" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    static MatchCursor decode(Long userId, String encoded) {
        if (encoded == null) {
            return new MatchCursor(null, Long.MAX_VALUE);
        }
        try {
            if (encoded.length() > 128) {
                throw new IllegalArgumentException();
            }
            var parts = new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8).split("\\|", -1);
            if (parts.length != 4 || !parts[0].equals("m1") || !Long.valueOf(parts[1]).equals(userId)) {
                throw new IllegalArgumentException();
            }
            var time = Instant.parse(parts[2]);
            long id = Long.parseLong(parts[3]);
            if (id < 1 || time.isBefore(MIN_TIMESTAMP) || !time.isBefore(MAX_TIMESTAMP_EXCLUSIVE)
                    || time.getNano() % 1_000 != 0) {
                throw new IllegalArgumentException();
            }
            return new MatchCursor(time, id);
        } catch (IllegalArgumentException | DateTimeException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", "Cursor is invalid for this user");
        }
    }
}
