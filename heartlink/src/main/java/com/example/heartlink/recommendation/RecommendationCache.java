package com.example.heartlink.recommendation;

import com.example.heartlink.recommendation.dto.RecommendationResponse;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.function.Supplier;

/** Short-lived in-process cache for recommendation pages. */
@Component
public class RecommendationCache {
    private final Cache<Key, RecommendationResponse> pages = Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(Duration.ofSeconds(30))
            .build();
    private final Cache<Long, Object> generations = Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterAccess(Duration.ofMinutes(1))
            .build();

    public RecommendationResponse get(Long userId, int limit, Long cursor,
                                      Supplier<RecommendationResponse> loader) {
        Object generation = generations.get(userId, ignored -> new Object());
        return pages.get(new Key(generation, limit, cursor), ignored -> loader.get());
    }

    public void invalidateUser(Long userId) {
        // A loader already in progress can only populate its old generation.
        // A new identity is generated even after eviction, so old pages cannot become visible again.
        generations.invalidate(userId);
    }

    private record Key(Object generation, int limit, Long cursor) { }
}
