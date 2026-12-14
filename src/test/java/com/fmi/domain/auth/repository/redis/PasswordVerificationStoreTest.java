package com.fmi.domain.auth.repository.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

@ExtendWith(MockitoExtension.class)
@DisplayName("PasswordVerificationStore")
class PasswordVerificationStoreTest {

    private static final String EMAIL = "member@finditem.kr";
    private static final String KEY = "password:verified:" + EMAIL;

    @Mock
    private StringRedisTemplate redis;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private PasswordVerificationStore store;

    @BeforeEach
    void setUp() {
        store = new PasswordVerificationStore(redis);
    }

    @Test
    @DisplayName("검증 완료 표시를 10분 동안 저장한다")
    void marksVerifiedForTenMinutes() {
        // given
        when(redis.opsForValue()).thenReturn(valueOperations);

        // when
        store.markVerified(EMAIL);

        // then
        verify(valueOperations).set(KEY, "true", Duration.ofMinutes(10));
    }

    @Test
    @DisplayName("표시가 있을 때만 검증 완료로 판단한다")
    void readsVerifiedMark() {
        // given
        when(redis.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(KEY)).thenReturn("true", (String) null);

        // when & then
        assertThat(store.isVerified(EMAIL)).isTrue();
        assertThat(store.isVerified(EMAIL)).isFalse();
    }

    @Test
    @DisplayName("검증 완료 표시를 소비하면 삭제한다")
    void consumesVerification() {
        // when
        store.consumeVerification(EMAIL);

        // then
        verify(redis).delete(KEY);
    }
}
