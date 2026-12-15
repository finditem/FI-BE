package com.fmi.domain.auth.web.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fmi.domain.user.user.data.User;
import com.fmi.domain.user.user.data.enums.Role;
import com.fmi.domain.user.user.repository.UserRepository;
import com.fmi.support.IntegrationTestSupport;
import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@AutoConfigureMockMvc
@DisplayName("임시 비밀번호 로그인 흐름")
class TemporaryPasswordLoginIntegrationTest extends IntegrationTestSupport {

    private static final String RESTRICTED_PATH = "/users/me/temperature";
    private static final String TEMPORARY_PASSWORD = "Temporary1!";
    private static final String ORIGINAL_PASSWORD = "Original1!";
    private static final String NEW_PASSWORD = "NewPassword1!";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private Clock clock;

    @Test
    @DisplayName("임시 비밀번호는 한 번만 로그인에 쓰고, 검증과 변경 전까지 다른 요청을 거절하며, 변경하면 제한이 풀린다")
    void temporaryLoginFlow() throws Exception {
        // given
        String email = "temp-" + UUID.randomUUID() + "@finditem.kr";
        createUserWithTemporaryPassword(email);

        // when: 임시 비밀번호로 처음 로그인
        MvcResult login = login(email, TEMPORARY_PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.temporaryPassword").value(true))
                .andReturn();
        Cookie[] temporaryCookies = login.getResponse().getCookies();

        // then: 같은 임시 비밀번호로 다시 로그인하면 거절
        login(email, TEMPORARY_PASSWORD).andExpect(status().isUnauthorized());

        // then: 허용 목록 밖의 요청은 거절
        mockMvc.perform(get(RESTRICTED_PATH).cookie(temporaryCookies))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH403-TEMPORARY_LOGIN_RESTRICTED"));

        // then: 토큰을 갱신해도 임시 로그인 상태와 제한 유지
        MvcResult refresh = mockMvc.perform(post("/auth/refresh").cookie(temporaryCookies))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.temporaryPassword").value(true))
                .andReturn();
        Cookie[] refreshedCookies = refresh.getResponse().getCookies();
        mockMvc.perform(get(RESTRICTED_PATH).cookie(refreshedCookies)).andExpect(status().isForbidden());

        // then: 검증 없이 변경 요청하면 거절
        changePassword(refreshedCookies)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("USER400-PASSWORD_NOT_VERIFIED"));

        // then: 임시 로그인 상태에서는 임시 비밀번호로 검증 가능
        verifyPassword(refreshedCookies, TEMPORARY_PASSWORD).andExpect(status().isOk());

        // then: 검증 뒤 변경하면 제한 없는 새 토큰 발급
        MvcResult change =
                changePassword(refreshedCookies).andExpect(status().isOk()).andReturn();
        Cookie[] unrestrictedCookies = change.getResponse().getCookies();
        assertThat(unrestrictedCookies).isNotEmpty();
        int restrictedStatus = mockMvc.perform(get(RESTRICTED_PATH).cookie(unrestrictedCookies))
                .andReturn()
                .getResponse()
                .getStatus();
        assertThat(restrictedStatus).isNotIn(401, 403);

        // then: 변경 뒤에는 새 비밀번호로만 로그인
        login(email, NEW_PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.temporaryPassword").value(false));
        login(email, TEMPORARY_PASSWORD).andExpect(status().isUnauthorized());
        login(email, ORIGINAL_PASSWORD).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("임시 비밀번호 발급 뒤 원래 비밀번호로 로그인하면 임시 로그인이 아니고 임시 비밀번호는 계속 쓸 수 있다")
    void originalPasswordLoginKeepsTemporaryPasswordUnused() throws Exception {
        // given
        String email = "temp-" + UUID.randomUUID() + "@finditem.kr";
        createUserWithTemporaryPassword(email);

        // when
        MvcResult login = login(email, ORIGINAL_PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.temporaryPassword").value(false))
                .andReturn();

        // then: 일반 로그인 토큰은 제한이 없고 임시 비밀번호로 로그인 가능
        int restrictedStatus = mockMvc.perform(
                        get(RESTRICTED_PATH).cookie(login.getResponse().getCookies()))
                .andReturn()
                .getResponse()
                .getStatus();
        assertThat(restrictedStatus).isNotIn(401, 403);
        login(email, TEMPORARY_PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.temporaryPassword").value(true));
    }

    @Test
    @DisplayName("일반 로그인 상태에서는 임시 비밀번호로 현재 비밀번호를 검증할 수 없다")
    void normalLoginRejectsTemporaryPasswordAsCurrentPassword() throws Exception {
        // given
        String email = "temp-" + UUID.randomUUID() + "@finditem.kr";
        createUserWithTemporaryPassword(email);
        Cookie[] normalCookies = login(email, ORIGINAL_PASSWORD)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getCookies();

        // when & then
        verifyPassword(normalCookies, TEMPORARY_PASSWORD)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("USER400-PASSWORD_INCORRECT"));
    }

    private void createUserWithTemporaryPassword(String email) {
        LocalDateTime now = LocalDateTime.now(clock);
        User user = User.builder()
                .email(email)
                .nickname("n" + UUID.randomUUID().toString().substring(0, 8))
                .role(Role.USER)
                .password(passwordEncoder.encode(ORIGINAL_PASSWORD))
                .profile_img("")
                .email_verified(true)
                .privacyPolicyAgreed(true)
                .termsOfServiceAgreed(true)
                .build();
        user.issueTemporaryPassword(passwordEncoder.encode(TEMPORARY_PASSWORD), now.plusHours(1), now);
        userRepository.save(user);
    }

    private org.springframework.test.web.servlet.ResultActions login(String email, String password) throws Exception {
        return mockMvc.perform(post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password)));
    }

    private org.springframework.test.web.servlet.ResultActions verifyPassword(Cookie[] cookies, String password)
            throws Exception {
        return mockMvc.perform(post("/users/me/password/verify")
                .cookie(cookies)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"%s\"}".formatted(password)));
    }

    private org.springframework.test.web.servlet.ResultActions changePassword(Cookie[] cookies) throws Exception {
        return mockMvc.perform(patch("/users/me/password")
                .cookie(cookies)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"newPassword\":\"%s\",\"newPasswordConfirm\":\"%s\"}"
                        .formatted(NEW_PASSWORD, NEW_PASSWORD)));
    }
}
