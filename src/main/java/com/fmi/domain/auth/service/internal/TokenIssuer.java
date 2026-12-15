package com.fmi.domain.auth.service.internal;

import com.fmi.domain.auth.data.IssuedTokens;
import com.fmi.domain.auth.data.enums.Provider;
import com.fmi.domain.auth.security.jwt.JwtTokenProvider;
import com.fmi.domain.auth.service.result.TokenIssueResult;
import com.fmi.domain.user.user.data.User;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class TokenIssuer {

    private final JwtTokenProvider jwtTokenProvider;

    public TokenIssueResult issue(User user, boolean isTemporaryPassword, Provider provider) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("userId", user.getId());
        claims.put("role", user.getRole().name());
        if (provider != null) {
            claims.put("provider", provider.name());
        }
        claims.put("purpose", "access");
        Map<String, Object> refreshClaims = new HashMap<>();
        if (isTemporaryPassword) {
            claims.put(JwtTokenProvider.TEMPORARY_PASSWORD_CLAIM, true);
            refreshClaims.put(JwtTokenProvider.TEMPORARY_PASSWORD_CLAIM, true);
        }

        String accessToken = jwtTokenProvider.createAccessToken(user.getEmail(), claims);
        String jti = UUID.randomUUID().toString();
        String refreshToken = jwtTokenProvider.createRefreshToken(user.getEmail(), jti, refreshClaims);
        Date accessExpiration = jwtTokenProvider.getExpiration(accessToken);
        Date refreshExpiration = jwtTokenProvider.getExpiration(refreshToken);

        IssuedTokens issuedTokens = new IssuedTokens(accessToken, accessExpiration, refreshToken, refreshExpiration);
        return new TokenIssueResult(issuedTokens, jti);
    }
}
