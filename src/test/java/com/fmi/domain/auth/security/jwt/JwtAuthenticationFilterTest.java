package com.fmi.domain.auth.security.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fmi.domain.auth.security.cookie.AuthCookieResolver;
import jakarta.servlet.FilterChain;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;

class JwtAuthenticationFilterTest {

    private JwtTokenProvider tokenProvider;
    private UserDetailsService userDetailsService;
    private AuthCookieResolver authCookieResolver;
    private JwtAuthenticationFilter filter;

    @BeforeEach
    void setUp() {
        tokenProvider = mock(JwtTokenProvider.class);
        userDetailsService = mock(UserDetailsService.class);
        authCookieResolver = mock(AuthCookieResolver.class);
        filter = new JwtAuthenticationFilter(tokenProvider, userDetailsService, authCookieResolver);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Nested
    @DisplayName("인증 토큰 조회")
    class ResolveAuthenticationToken {

        @Test
        @DisplayName("액세스 토큰 쿠키가 있으면 Authorization 헤더보다 먼저 사용한다")
        void prefersAccessTokenCookie() throws Exception {
            // given
            MockHttpServletRequest request = new MockHttpServletRequest();
            request.addHeader("Authorization", "Bearer header-token");
            UserDetails userDetails = userDetails("member@finditem.kr");
            when(authCookieResolver.findAccessToken(request)).thenReturn(Optional.of("cookie-token"));
            when(tokenProvider.validateToken("cookie-token")).thenReturn(true);
            when(tokenProvider.getSubject("cookie-token")).thenReturn("member@finditem.kr");
            when(userDetailsService.loadUserByUsername("member@finditem.kr")).thenReturn(userDetails);

            // when
            filter.doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));

            // then
            verify(tokenProvider).validateToken("cookie-token");
            assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal())
                    .isEqualTo(userDetails);
        }

        @Test
        @DisplayName("액세스 토큰 쿠키가 없으면 Bearer 토큰을 사용한다")
        void fallsBackToBearerToken() throws Exception {
            // given
            MockHttpServletRequest request = new MockHttpServletRequest();
            request.addHeader("Authorization", "Bearer header-token");
            UserDetails userDetails = userDetails("member@finditem.kr");
            when(authCookieResolver.findAccessToken(request)).thenReturn(Optional.empty());
            when(tokenProvider.validateToken("header-token")).thenReturn(true);
            when(tokenProvider.getSubject("header-token")).thenReturn("member@finditem.kr");
            when(userDetailsService.loadUserByUsername("member@finditem.kr")).thenReturn(userDetails);

            // when
            filter.doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));

            // then
            verify(tokenProvider).validateToken("header-token");
            assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal())
                    .isEqualTo(userDetails);
        }
    }

    @Nested
    @DisplayName("임시 로그인 토큰")
    class TemporaryLoginToken {

        @Test
        @DisplayName("허용 목록 밖의 요청은 403으로 거절하고 다음 필터로 넘기지 않는다")
        void rejectsRequestOutsideAllowList() throws Exception {
            // given
            MockHttpServletRequest request = temporaryLoginRequest("GET", "/users/me");
            MockHttpServletResponse response = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);

            // when
            filter.doFilter(request, response, chain);

            // then
            assertThat(response.getStatus()).isEqualTo(403);
            assertThat(response.getContentAsString()).contains("AUTH403-TEMPORARY_LOGIN_RESTRICTED");
            verify(chain, never()).doFilter(request, response);
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        }

        @Test
        @DisplayName("공개 조회 API도 임시 로그인 토큰이면 거절한다")
        void rejectsPublicEndpoint() throws Exception {
            // given
            MockHttpServletRequest request = temporaryLoginRequest("GET", "/posts/1");
            MockHttpServletResponse response = new MockHttpServletResponse();

            // when
            filter.doFilter(request, response, mock(FilterChain.class));

            // then
            assertThat(response.getStatus()).isEqualTo(403);
        }

        @Test
        @DisplayName("현재 비밀번호 검증, 비밀번호 변경과 인증 API 요청은 허용하고 임시 로그인 표시를 남긴다")
        void allowsPasswordAndAuthRequests() throws Exception {
            String[][] allowed = {
                {"POST", "/users/me/password/verify"},
                {"PATCH", "/users/me/password"},
                {"POST", "/auth/refresh"},
                {"POST", "/auth/logout"},
                {"OPTIONS", "/users/me"}
            };
            for (String[] target : allowed) {
                // given
                MockHttpServletRequest request = temporaryLoginRequest(target[0], target[1]);
                MockHttpServletResponse response = new MockHttpServletResponse();
                FilterChain chain = mock(FilterChain.class);

                // when
                filter.doFilter(request, response, chain);

                // then
                assertThat(response.getStatus()).as(target[0] + " " + target[1]).isEqualTo(200);
                verify(chain).doFilter(request, response);
                assertThat(request.getAttribute(JwtAuthenticationFilter.TEMPORARY_LOGIN_ATTRIBUTE))
                        .isEqualTo(true);
            }
        }

        @Test
        @DisplayName("같은 경로라도 메서드가 다르면 거절한다")
        void rejectsDifferentMethodOnPasswordPath() throws Exception {
            // given
            MockHttpServletRequest request = temporaryLoginRequest("DELETE", "/users/me/password");
            MockHttpServletResponse response = new MockHttpServletResponse();

            // when
            filter.doFilter(request, response, mock(FilterChain.class));

            // then
            assertThat(response.getStatus()).isEqualTo(403);
        }

        private MockHttpServletRequest temporaryLoginRequest(String method, String path) {
            MockHttpServletRequest request = new MockHttpServletRequest(method, path);
            request.setServletPath(path);
            when(authCookieResolver.findAccessToken(request)).thenReturn(Optional.of("temporary-token"));
            when(tokenProvider.validateToken("temporary-token")).thenReturn(true);
            when(tokenProvider.isTemporaryPassword("temporary-token")).thenReturn(true);
            lenient().when(tokenProvider.getSubject("temporary-token")).thenReturn("member@finditem.kr");
            lenient()
                    .when(userDetailsService.loadUserByUsername("member@finditem.kr"))
                    .thenReturn(userDetails("member@finditem.kr"));
            return request;
        }
    }

    @Test
    @DisplayName("일반 토큰이면 임시 로그인 표시를 남기지 않고 요청을 통과시킨다")
    void passesNormalTokenWithoutTemporaryMark() throws Exception {
        // given
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/users/me");
        request.setServletPath("/users/me");
        when(authCookieResolver.findAccessToken(request)).thenReturn(Optional.of("normal-token"));
        when(tokenProvider.validateToken("normal-token")).thenReturn(true);
        when(tokenProvider.getSubject("normal-token")).thenReturn("member@finditem.kr");
        when(userDetailsService.loadUserByUsername("member@finditem.kr")).thenReturn(userDetails("member@finditem.kr"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        // when
        filter.doFilter(request, response, chain);

        // then
        verify(chain).doFilter(request, response);
        assertThat(request.getAttribute(JwtAuthenticationFilter.TEMPORARY_LOGIN_ATTRIBUTE))
                .isEqualTo(false);
    }

    private UserDetails userDetails(String username) {
        return User.withUsername(username)
                .password("password")
                .authorities("ROLE_USER")
                .build();
    }
}
