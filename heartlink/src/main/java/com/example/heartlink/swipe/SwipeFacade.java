package com.example.heartlink.swipe;

import com.example.heartlink.common.error.ApiException;
import com.example.heartlink.swipe.dto.SwipeRequest;
import com.example.heartlink.swipe.dto.SwipeResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/** Calls SwipeService through its Spring proxy; each invocation gets a fresh transaction. */
@Service
public class SwipeFacade {
    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    private final SwipeService swipeService;
    private final int maxAttempts;
    private final long baseBackoffMs;
    private final long maxBackoffMs;
    private final Sleeper sleeper;

    @Autowired
    public SwipeFacade(SwipeService swipeService,
                       @Value("${heartlink.swipe.retry.max-attempts:3}") int maxAttempts,
                       @Value("${heartlink.swipe.retry.base-backoff-ms:50}") long baseBackoffMs,
                       @Value("${heartlink.swipe.retry.max-backoff-ms:500}") long maxBackoffMs) {
        this(swipeService, maxAttempts, baseBackoffMs, maxBackoffMs, Thread::sleep);
    }

    SwipeFacade(SwipeService swipeService, int maxAttempts, long baseBackoffMs,
                long maxBackoffMs, Sleeper sleeper) {
        if (maxAttempts < 1 || baseBackoffMs < 0 || maxBackoffMs < baseBackoffMs) {
            throw new IllegalArgumentException("Invalid swipe retry configuration");
        }
        this.swipeService = swipeService;
        this.maxAttempts = maxAttempts;
        this.baseBackoffMs = baseBackoffMs;
        this.maxBackoffMs = maxBackoffMs;
        this.sleeper = sleeper;
    }

    public SwipeResponse swipe(Long userId, SwipeRequest request, String idempotencyKey) {
        for (int attempt = 1; ; attempt++) {
            try {
                // This call crosses the SwipeService Spring proxy, so its failed transaction has
                // rolled back before this facade starts the next invocation.
                return swipeService.swipe(userId, request, idempotencyKey);
            } catch (RuntimeException failure) {
                if (!SwipeRetryPolicy.shouldRetry(failure)) throw failure;
                if (attempt >= maxAttempts) {
                    throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SWIPE_BUSY",
                            "Swipe is temporarily busy; retry the request", retryAfterSeconds(), failure);
                }
            }
            pauseWithJitter(attempt);
        }
    }

    private void pauseWithJitter(int attempt) {
        long ceiling = baseBackoffMs;
        for (int i = 1; i < attempt && ceiling < maxBackoffMs; i++) {
            ceiling = Math.min(maxBackoffMs, ceiling > Long.MAX_VALUE / 2 ? maxBackoffMs : ceiling * 2);
        }
        long delay = ceiling == 0 ? 0 : ThreadLocalRandom.current().nextLong(ceiling + 1);
        try {
            sleeper.sleep(delay);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SWIPE_BUSY",
                    "Swipe retry was interrupted", retryAfterSeconds(), interrupted);
        }
    }

    private long retryAfterSeconds() {
        return Math.max(1, TimeUnit.MILLISECONDS.toSeconds(maxBackoffMs + 999));
    }
}
