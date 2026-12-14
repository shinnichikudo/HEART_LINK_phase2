package com.example.heartlink.recommendation;

import com.example.heartlink.common.error.ApiException;
import com.example.heartlink.repository.RecommendationProfileProjection;
import com.example.heartlink.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class RecommendationServiceTests {
    final UserRepository users = mock(UserRepository.class);
    final RecommendationCache cache = new RecommendationCache();
    final RecommendationService service = new RecommendationService(users, cache);

    @Test
    void rejectsOutOfRangeLimitsBeforeQuerying() {
        for (int limit : new int[]{-1, 0, 51}) {
            assertThatThrownBy(() -> service.list(1L, limit)).isInstanceOfSatisfying(ApiException.class,
                    e -> assertThat(e.getStatus().value()).isEqualTo(400));
        }
        verifyNoInteractions(users);
    }

    @Test
    void deletedUserCannotReadRecommendations() {
        assertThatThrownBy(() -> service.list(1L, 20)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getStatus().value()).isEqualTo(401));
    }

    @Test
    void cachesPublicProfilesAndReloadsAnEmptyPageAfterInvalidation() {
        when(users.existsById(1L)).thenReturn(true);
        when(users.findRecommendations(1L, PageRequest.of(0, 2)))
                .thenReturn(List.of(profile(2L, "Binh", "Hello")))
                .thenReturn(List.of());

        var result = service.list(1L, 1);
        assertThat(result.items()).hasSize(1);
        assertThat(result.items().getFirst().id()).isEqualTo(2L);
        assertThat(service.list(1L, 1)).isEqualTo(result);
        verify(users).findRecommendations(1L, PageRequest.of(0, 2));

        cache.invalidateUser(1L);
        assertThat(service.list(1L, 1).items()).isEmpty();
        verify(users, times(2)).findRecommendations(1L, PageRequest.of(0, 2));
    }

    @Test
    void invalidationDuringLoadDoesNotExposeTheOldPageToLaterRequests() throws Exception {
        var oldLoadStarted = new CountDownLatch(1);
        var finishOldLoad = new CountDownLatch(1);
        when(users.existsById(1L)).thenReturn(true);
        when(users.findRecommendations(1L, PageRequest.of(0, 2)))
                .thenAnswer(invocation -> {
                    oldLoadStarted.countDown();
                    assertThat(finishOldLoad.await(5, TimeUnit.SECONDS)).isTrue();
                    return List.of(profile(2L, "Binh", "Hello"));
                })
                .thenReturn(List.of());

        try (var pool = Executors.newSingleThreadExecutor()) {
            var oldPage = pool.submit(() -> service.list(1L, 1));
            try {
                assertThat(oldLoadStarted.await(5, TimeUnit.SECONDS)).isTrue();
                cache.invalidateUser(1L);
            } finally {
                finishOldLoad.countDown();
            }

            assertThat(oldPage.get(5, TimeUnit.SECONDS).items()).hasSize(1);
            assertThat(service.list(1L, 1).items()).isEmpty();
        }
    }

    private RecommendationProfileProjection profile(Long id, String name, String bio) {
        return new RecommendationProfileProjection() {
            @Override
            public Long getId() {
                return id;
            }

            @Override
            public String getName() {
                return name;
            }

            @Override
            public String getBio() {
                return bio;
            }
        };
    }
}
