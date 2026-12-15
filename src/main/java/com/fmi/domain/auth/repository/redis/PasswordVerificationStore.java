package com.fmi.domain.auth.repository.redis;

import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class PasswordVerificationStore {

    private static final String VERIFIED_KEY_PREFIX = "password:verified:";
    private static final Duration VERIFIED_TTL = Duration.ofMinutes(10);

    private final StringRedisTemplate redis;

    public void markVerified(String email) {
        redis.opsForValue().set(VERIFIED_KEY_PREFIX + email, "true", VERIFIED_TTL);
    }

    public boolean isVerified(String email) {
        return "true".equals(redis.opsForValue().get(VERIFIED_KEY_PREFIX + email));
    }

    public void consumeVerification(String email) {
        redis.delete(VERIFIED_KEY_PREFIX + email);
    }
}
