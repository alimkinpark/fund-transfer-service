package com.alimkinpark.transfer.service;

import com.alimkinpark.transfer.config.RateLimitProperties;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TokenBucketRateLimiterTest {

    @Test
    void allowsUpToCapacityThenRejects() {
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(
                new RateLimitProperties(3, Duration.ofMinutes(1), 100));

        for (int i = 0; i < 3; i++) {
            TokenBucketRateLimiter.Decision decision = limiter.tryConsume("key-0");
            assertThat(decision.allowed()).isTrue();
            assertThat(decision.remainingTokens()).isEqualTo(2 - i);
        }

        TokenBucketRateLimiter.Decision rejected = limiter.tryConsume("key-0");
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.remainingTokens()).isZero();
        assertThat(rejected.retryAfterNanos()).isPositive();
    }

    @Test
    void bucketsAreIsolatedPerClient() {
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(
                new RateLimitProperties(1, Duration.ofMinutes(1), 100));

        assertThat(limiter.tryConsume("key-0").allowed()).isTrue();
        assertThat(limiter.tryConsume("key-0").allowed()).isFalse();
        assertThat(limiter.tryConsume("key-1").allowed()).isTrue();
    }

    @Test
    void retryAfterIsAtLeastOneSecondAndRoundedUp() {
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(
                new RateLimitProperties(1, Duration.ofMinutes(1), 100));

        assertThat(limiter.retryAfterSeconds(0)).isEqualTo(1);
        assertThat(limiter.retryAfterSeconds(1)).isEqualTo(1);
        assertThat(limiter.retryAfterSeconds(Duration.ofMillis(1_100).toNanos())).isEqualTo(2);
        assertThat(limiter.retryAfterSeconds(Duration.ofSeconds(30).toNanos())).isEqualTo(30);
    }

    @Test
    void tokensRefillOverTime() throws InterruptedException {
        // 1 token per 50 ms so the test is fast and deterministic enough.
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(
                new RateLimitProperties(1, Duration.ofMillis(50), 100));

        assertThat(limiter.tryConsume("key-0").allowed()).isTrue();
        assertThat(limiter.tryConsume("key-0").allowed()).isFalse();
        Thread.sleep(120);
        assertThat(limiter.tryConsume("key-0").allowed()).isTrue();
    }

    @Test
    void invalidConfigurationIsRejected() {
        assertThatThrownBy(() -> new RateLimitProperties(0, Duration.ofMinutes(1), 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimitProperties(1, Duration.ZERO, 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimitProperties(1, Duration.ofMinutes(1), 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
