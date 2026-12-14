package com.fmi.domain.auth.security.jwt;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("JwtTokenProvider")
class JwtTokenProviderTest {

    private final JwtTokenProvider tokenProvider = new JwtTokenProvider(
            "test-secret-for-jwt-token-provider-test-0123456789", "test-issuer", 900_000L, 1_200_000L);

    @Test
    @DisplayName("임시 로그인 표시를 담은 access token은 임시 비밀번호 토큰으로 판단한다")
    void readsTemporaryClaimFromAccessToken() {
        String token = tokenProvider.createAccessToken(
                "member@finditem.kr", Map.of(JwtTokenProvider.TEMPORARY_PASSWORD_CLAIM, true));

        assertThat(tokenProvider.isTemporaryPassword(token)).isTrue();
    }

    @Test
    @DisplayName("임시 로그인 표시를 담은 refresh token은 임시 비밀번호 토큰으로 판단한다")
    void readsTemporaryClaimFromRefreshToken() {
        String token = tokenProvider.createRefreshToken(
                "member@finditem.kr", "jti", Map.of(JwtTokenProvider.TEMPORARY_PASSWORD_CLAIM, true));

        assertThat(tokenProvider.isTemporaryPassword(token)).isTrue();
    }

    @Test
    @DisplayName("표시가 없는 토큰은 임시 비밀번호 토큰이 아니다")
    void treatsTokenWithoutClaimAsNormal() {
        String accessToken = tokenProvider.createAccessToken("member@finditem.kr", Map.of("purpose", "access"));
        String refreshToken = tokenProvider.createRefreshToken("member@finditem.kr", "jti", Map.of());

        assertThat(tokenProvider.isTemporaryPassword(accessToken)).isFalse();
        assertThat(tokenProvider.isTemporaryPassword(refreshToken)).isFalse();
    }
}
