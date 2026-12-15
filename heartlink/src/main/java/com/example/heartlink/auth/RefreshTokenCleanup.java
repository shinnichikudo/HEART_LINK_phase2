package com.example.heartlink.auth;

import com.example.heartlink.repository.RefreshTokenRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

@Component
public class RefreshTokenCleanup {
    private static final Logger log = LoggerFactory.getLogger(RefreshTokenCleanup.class);

    private final RefreshTokenRepository tokens;
    private final Clock clock;
    private final Duration retention;
    private final int batchSize;

    public RefreshTokenCleanup(RefreshTokenRepository tokens, Clock clock,
                               @Value("${app.refresh-token-cleanup.retention-days:7}") int retentionDays,
                               @Value("${app.refresh-token-cleanup.batch-size:500}") int batchSize) {
        if (retentionDays < 0 || batchSize < 1) {
            throw new IllegalArgumentException("Refresh token cleanup requires nonnegative retention-days and positive batch-size");
        }
        this.tokens = tokens;
        this.clock = clock;
        this.retention = Duration.ofDays(retentionDays);
        this.batchSize = batchSize;
    }

    @Scheduled(cron = "${app.refresh-token-cleanup.cron:0 * * * * *}", zone = "UTC")
    public void cleanUp() {
        var cutoff = clock.instant().minus(retention);
        int expired = tokens.deleteExpiredBatch(cutoff, batchSize);
        int revoked = tokens.deleteRevokedBatch(cutoff, batchSize);
        if (expired + (long) revoked > 0) {
            log.info("Removed {} expired and {} revoked refresh tokens", expired, revoked);
        }
    }
}
