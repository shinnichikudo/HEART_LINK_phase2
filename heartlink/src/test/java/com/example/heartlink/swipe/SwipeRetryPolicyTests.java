package com.example.heartlink.swipe;

import com.example.heartlink.common.error.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

class SwipeRetryPolicyTests {
    @ParameterizedTest
    @ValueSource(strings = {"40P01", "55P03", "40001"})
    void retriesKnownAbortedTransactionStates(String sqlState) {
        assertThat(SwipeRetryPolicy.shouldRetry(new RuntimeException(new SQLException("retry", sqlState)))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"23505", "08006", "08001", "99999"})
    void doesNotRetryUniqueConnectionOrUnknownFailures(String sqlState) {
        assertThat(SwipeRetryPolicy.shouldRetry(new RuntimeException(new SQLException("failure", sqlState)))).isFalse();
    }

    @Test
    void businessExceptionIsNeverRetriedEvenIfItWrapsRetryableSqlState() {
        var failure = new ApiException(HttpStatus.CONFLICT, "ALREADY_SWIPED", "already swiped");
        failure.initCause(new SQLException("deadlock", "40P01"));

        assertThat(SwipeRetryPolicy.shouldRetry(failure)).isFalse();
    }

    @Test
    void uniqueViolationTakesPrecedenceWhenNestedWithRetryableState() {
        SQLException unique = new SQLException("duplicate", "23505");
        unique.setNextException(new SQLException("deadlock", "40P01"));

        assertThat(SwipeRetryPolicy.shouldRetry(unique)).isFalse();
    }
}
