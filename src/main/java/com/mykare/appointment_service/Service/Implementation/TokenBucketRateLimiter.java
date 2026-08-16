package com.mykare.appointment_service.Service.Implementation;

import com.mykare.appointment_service.Config.RateLimitProperties;
import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class TokenBucketRateLimiter {

    private final RateLimitProperties properties;
    private final Clock clock;
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();

    public TokenBucketRateLimiter(RateLimitProperties properties) {
        this(properties, Clock.systemUTC());
    }

    TokenBucketRateLimiter(RateLimitProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    public RateLimitDecision tryConsume(String key) {
        validateConfiguration();
        long now = clock.millis();
        Bucket bucket = buckets.computeIfAbsent(key, ignored -> new Bucket(properties.getCapacity(), now));
        return bucket.tryConsume(now, properties);
    }

    @Scheduled(fixedDelayString = "${app.rate-limit.cleanup-interval:600000}")
    public void removeInactiveBuckets() {
        long cutoff = clock.millis() - properties.getRefillPeriod().multipliedBy(10).toMillis();
        buckets.entrySet().removeIf(entry -> entry.getValue().lastAccessedBefore(cutoff));
    }

    private void validateConfiguration() {
        if (properties.getCapacity() < 1 || properties.getRefillTokens() < 1
                || properties.getRefillPeriod() == null || properties.getRefillPeriod().isZero()
                || properties.getRefillPeriod().isNegative()) {
            throw new IllegalStateException("Rate-limit capacity, refill tokens and refill period must be positive");
        }
    }

    private static final class Bucket {
        private double tokens;
        private long lastRefillMillis;

        private Bucket(int capacity, long now) {
            this.tokens = capacity;
            this.lastRefillMillis = now;
        }

        private synchronized RateLimitDecision tryConsume(long now, RateLimitProperties properties) {
            long periodMillis = properties.getRefillPeriod().toMillis();
            long elapsed = Math.max(0, now - lastRefillMillis);
            double refill = elapsed * (double) properties.getRefillTokens() / periodMillis;
            tokens = Math.min(properties.getCapacity(), tokens + refill);
            lastRefillMillis = now;

            if (tokens >= 1) {
                tokens -= 1;
                return new RateLimitDecision(true, (int) Math.floor(tokens), 0);
            }

            double missingTokens = 1 - tokens;
            long retryMillis = (long) Math.ceil(missingTokens * periodMillis / properties.getRefillTokens());
            long retrySeconds = Math.max(1, (long) Math.ceil(retryMillis / 1000.0));
            return new RateLimitDecision(false, 0, retrySeconds);
        }

        private synchronized boolean lastAccessedBefore(long cutoff) {
            return lastRefillMillis < cutoff;
        }
    }

    public record RateLimitDecision(boolean allowed, int remaining, long retryAfterSeconds) {}
}
