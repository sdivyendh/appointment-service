package com.mykare.appointment_service.Service.Implementation;

import com.mykare.appointment_service.Config.RateLimitProperties;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

class TokenBucketRateLimiterTest {

    @Test
    void rejectsAfterCapacityAndRefillsOverTime() {
        RateLimitProperties properties = properties(2, 2, Duration.ofMinutes(1));
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(properties, clock);

        assertThat(limiter.tryConsume("user:a").allowed()).isTrue();
        assertThat(limiter.tryConsume("user:a").allowed()).isTrue();
        var rejected = limiter.tryConsume("user:a");
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.retryAfterSeconds()).isEqualTo(30);

        clock.advance(Duration.ofSeconds(30));
        assertThat(limiter.tryConsume("user:a").allowed()).isTrue();
    }

    @Test
    void maintainsIndependentBucketsPerClient() {
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(
                properties(1, 1, Duration.ofMinutes(1)),
                new MutableClock(Instant.parse("2026-01-01T00:00:00Z")));

        assertThat(limiter.tryConsume("ip:one").allowed()).isTrue();
        assertThat(limiter.tryConsume("ip:one").allowed()).isFalse();
        assertThat(limiter.tryConsume("ip:two").allowed()).isTrue();
    }

    private RateLimitProperties properties(int capacity, int tokens, Duration period) {
        RateLimitProperties properties = new RateLimitProperties();
        properties.setCapacity(capacity);
        properties.setRefillTokens(tokens);
        properties.setRefillPeriod(period);
        return properties;
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) { this.instant = instant; }
        private void advance(Duration duration) { instant = instant.plus(duration); }
        @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return instant; }
    }
}
