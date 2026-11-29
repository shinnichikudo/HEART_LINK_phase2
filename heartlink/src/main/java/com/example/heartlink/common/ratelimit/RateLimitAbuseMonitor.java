package com.example.heartlink.common.ratelimit;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/** Emits a lightweight signal when one user repeatedly ignores the rate-limit response. */
@Component
public class RateLimitAbuseMonitor {
    public static final int SIGNAL_THRESHOLD = 5;
    public static final Duration WINDOW = Duration.ofMinutes(1);

    private final ConcurrentHashMap<Key, Counter> denials = new ConcurrentHashMap<>();
    private final Clock clock;

    public RateLimitAbuseMonitor(Clock clock) {
        this.clock = clock;
    }

    /** Returns true once when the threshold is reached for a user and operation in the current window. */
    public boolean recordDenial(Long userId, String operation) {
        var key = new Key(userId, operation);
        var now = clock.instant();
        var thresholdReached = new AtomicBoolean(false);
        denials.compute(key, (ignored, current) -> {
            if (current == null || !now.isBefore(current.startedAt().plus(WINDOW))) {
                return new Counter(now, 1);
            }
            int count = current.count() + 1;
            thresholdReached.set(count == SIGNAL_THRESHOLD);
            return new Counter(current.startedAt(), count);
        });
        return thresholdReached.get();
    }

    @Scheduled(fixedDelay = 300_000)
    public void removeExpiredWindows() {
        Instant cutoff = clock.instant().minus(WINDOW);
        for (Key key : denials.keySet()) {
            denials.computeIfPresent(key, (ignored, counter) -> counter.startedAt().isBefore(cutoff) ? null : counter);
        }
    }

    private record Key(Long userId, String operation) { }
    private record Counter(Instant startedAt, int count) { }
}