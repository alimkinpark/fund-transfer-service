package com.alimkinpark.transfer.service;

import com.alimkinpark.transfer.service.TokenBucketRateLimiter;
import com.alimkinpark.transfer.config.RateLimitProperties;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.Refill;
import org.springframework.stereotype.Component;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Per-client token bucket limiter. State is in-memory and scoped to one instance; see README for
 * the multi-instance tradeoff.
 */
@Component
public class TokenBucketRateLimiter {

    public record Decision(boolean allowed, long remainingTokens, long retryAfterNanos) {
    }

    private final RateLimitProperties properties;
    private final Cache<String, Bucket> buckets;

    public TokenBucketRateLimiter(RateLimitProperties properties) {
        this.properties = properties;
        this.buckets = Caffeine.newBuilder()
                .maximumSize(properties.maxBuckets())
                .build();
    }

    public Decision tryConsume(String clientKey) {
        Bucket bucket = buckets.get(clientKey, key -> newBucket());
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        return new Decision(probe.isConsumed(), probe.getRemainingTokens(),
                probe.isConsumed() ? 0L : probe.getNanosToWaitForRefill());
    }

    public long capacity() {
        return properties.capacity();
    }

    public Duration refillPeriod() {
        return properties.refillPeriod();
    }

    public long retryAfterSeconds(long retryAfterNanos) {
        if (retryAfterNanos <= 0) {
            return 1;
        }
        return Math.max(1, (long) Math.ceil(retryAfterNanos / (double) TimeUnit.SECONDS.toNanos(1)));
    }

    private Bucket newBucket() {
        Bandwidth limit = Bandwidth.classic(properties.capacity(),
                Refill.greedy(properties.capacity(), properties.refillPeriod()));
        return Bucket.builder().addLimit(limit).build();
    }
}
