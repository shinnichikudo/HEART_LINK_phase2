package com.example.heartlink.swipe;

import com.example.heartlink.common.error.ApiException;
import com.example.heartlink.common.error.GlobalExceptionHandler;
import com.example.heartlink.swipe.dto.SwipeRequest;
import com.example.heartlink.swipe.dto.SwipeResponse;
import jakarta.persistence.PersistenceException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class SwipeFacadeTests {
    private final SwipeService service = mock(SwipeService.class);
    private final SwipeRequest request = new SwipeRequest(2L, "like", "same-key");

    @Test
    void retriesWithTheSameIdempotencyKeyAndBoundedJitterThenSucceeds() {
        when(service.swipe(1L, request, "same-key"))
                .thenThrow(sqlFailure("55P03"))
                .thenThrow(sqlFailure("40P01"))
                .thenReturn(new SwipeResponse(7L, false, null));
        List<Long> delays = new ArrayList<>();
        SwipeFacade facade = new SwipeFacade(service, 3, 50, 100, delays::add);

        assertThat(facade.swipe(1L, request, "same-key").swipeId()).isEqualTo(7L);

        verify(service, times(3)).swipe(1L, request, "same-key");
        assertThat(delays).hasSize(2).allSatisfy(delay -> assertThat(delay).isBetween(0L, 100L));
    }

    @Test
    void returns503WithSwipeBusyAndRetryAfterAfterFinalRetryableFailure() {
        when(service.swipe(1L, request, "same-key")).thenThrow(sqlFailure("40001"));
        SwipeFacade facade = new SwipeFacade(service, 3, 50, 100, ignored -> {});

        assertThatThrownBy(() -> facade.swipe(1L, request, "same-key"))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(error.getCode()).isEqualTo("SWIPE_BUSY");
                    assertThat(new GlobalExceptionHandler().handleApiException(error)
                            .getHeaders().getFirst("Retry-After")).isEqualTo("1");
                });
        verify(service, times(3)).swipe(1L, request, "same-key");
    }

    @Test
    void doesNotRetryBusinessUniqueOrConnectionFailures() {
        var business = new ApiException(HttpStatus.CONFLICT, "ALREADY_SWIPED", "already swiped");
        when(service.swipe(1L, request, "same-key"))
                .thenThrow(business)
                .thenThrow(sqlFailure("23505"))
                .thenThrow(sqlFailure("08006"));
        SwipeFacade facade = new SwipeFacade(service, 3, 50, 100, ignored -> {
            throw new AssertionError("Non-retryable failures must not back off");
        });

        assertThatThrownBy(() -> facade.swipe(1L, request, "same-key")).isSameAs(business);
        assertThatThrownBy(() -> facade.swipe(1L, request, "same-key")).isInstanceOf(PersistenceException.class);
        assertThatThrownBy(() -> facade.swipe(1L, request, "same-key")).isInstanceOf(PersistenceException.class);
        verify(service, times(3)).swipe(1L, request, "same-key");
    }

    private static PersistenceException sqlFailure(String state) {
        return new PersistenceException("database failure", new SQLException("database failure", state));
    }
}
