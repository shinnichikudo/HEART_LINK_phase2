package com.example.heartlink.common.ratelimit;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitAbuseMonitorTests {
    @Test
    void signalsOnTheFifthDenialAndOnlyOncePerWindow() {
        var clock = new MutableClock(Instant.parse("2026-11-29T00:00:00Z"));
        var monitor = new RateLimitAbuseMonitor(clock);

        for (int denial = 1; denial < RateLimitAbuseMonitor.SIGNAL_THRESHOLD; denial++) {
            assertThat(monitor.recordDenial(7L, "swipe")).isFalse();
        }
        assertThat(monitor.recordDenial(7L, "swipe")).isTrue();
        assertThat(monitor.recordDenial(7L, "swipe")).isFalse();
        assertThat(monitor.recordDenial(8L, "swipe")).isFalse();
        assertThat(monitor.recordDenial(7L, "chat-send")).isFalse();

        clock.advance(RateLimitAbuseMonitor.WINDOW);
        for (int denial = 1; denial < RateLimitAbuseMonitor.SIGNAL_THRESHOLD; denial++) {
            assertThat(monitor.recordDenial(7L, "swipe")).isFalse();
        }
        assertThat(monitor.recordDenial(7L, "swipe")).isTrue();
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}