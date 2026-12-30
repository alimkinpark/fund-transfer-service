package com.alimkinpark.transfer.config;

import com.alimkinpark.transfer.config.RateLimitProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "app.rate-limit")
public record RateLimitProperties(long capacity, Duration refillPeriod, long maxBuckets) {

    public RateLimitProperties {
        if (capacity <= 0) {
            throw new IllegalArgumentException("app.rate-limit.capacity must be positive");
        }
        if (refillPeriod == null || refillPeriod.isNegative() || refillPeriod.isZero()) {
            throw new IllegalArgumentException("app.rate-limit.refill-period must be positive");
        }
        if (maxBuckets <= 0) {
            throw new IllegalArgumentException("app.rate-limit.max-buckets must be positive");
        }
    }
}
