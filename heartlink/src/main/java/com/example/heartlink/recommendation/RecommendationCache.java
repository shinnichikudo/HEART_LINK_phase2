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

    public RecommendationResponse get(Long userId, int limit, Long cursor,
                                      Supplier<RecommendationResponse> loader) {
        return pages.get(new Key(userId, limit, cursor), ignored -> loader.get());
    }

    public void invalidateUser(Long userId) {
        pages.asMap().keySet().removeIf(key -> key.userId().equals(userId));
    }

    private record Key(Long userId, int limit, Long cursor) { }
}
