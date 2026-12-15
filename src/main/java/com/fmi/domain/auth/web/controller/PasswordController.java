package com.fmi.domain.auth.web.controller;

import com.fmi.domain.auth.data.IssuedTokens;
import com.fmi.domain.auth.security.cookie.AuthCookieFactory;
import com.fmi.domain.auth.security.jwt.JwtAuthenticationFilter;
import com.fmi.domain.auth.service.PasswordService;
import com.fmi.domain.auth.web.dto.request.PasswordChangeRequest;
import com.fmi.domain.auth.web.dto.request.PasswordVerifyRequest;
import com.fmi.domain.auth.web.swagger.PasswordSwagger;
import com.fmi.global.apiPayload.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class PasswordController implements PasswordSwagger {

    private final PasswordService passwordService;
    private final AuthCookieFactory authCookieFactory;

    @PostMapping("/users/me/password/verify")
    @Override
    public ApiResponse<Void> verifyPassword(
            @AuthenticationPrincipal UserDetails userDetails,
            @Valid @RequestBody PasswordVerifyRequest request,
            HttpServletRequest httpRequest) {
        boolean isTemporaryLogin =
                Boolean.TRUE.equals(httpRequest.getAttribute(JwtAuthenticationFilter.TEMPORARY_LOGIN_ATTRIBUTE));
        passwordService.verify(userDetails.getUsername(), request, isTemporaryLogin);
        return ApiResponse.onSuccess(null);
    }

    @PatchMapping("/users/me/password")
    @Override
    public ResponseEntity<ApiResponse<Void>> changePassword(
            @AuthenticationPrincipal UserDetails userDetails,
            @Valid @RequestBody PasswordChangeRequest request,
            HttpServletRequest httpRequest) {
        IssuedTokens issuedTokens = passwordService.change(
                userDetails.getUsername(), request.getNewPassword(), request.getNewPasswordConfirm());

        ResponseCookie accessCookie = authCookieFactory.createAccessCookie(
                httpRequest, issuedTokens.accessToken(), issuedTokens.accessExpiration());
        ResponseCookie refreshCookie = authCookieFactory.createRefreshCookie(
                httpRequest, issuedTokens.refreshToken(), issuedTokens.refreshExpiration());

        return ResponseEntity.ok()
                .header("Set-Cookie", accessCookie.toString())
                .header("Set-Cookie", refreshCookie.toString())
                .body(ApiResponse.onSuccess(null));
    }
}
