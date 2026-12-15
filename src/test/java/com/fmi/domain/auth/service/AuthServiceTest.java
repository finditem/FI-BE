package com.fmi.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fmi.domain.admin.web.dto.request.AdminSignupRequest;
import com.fmi.domain.auth.event.UserSignedUpEvent;
import com.fmi.domain.auth.service.internal.PasswordValidator;
import com.fmi.domain.auth.service.internal.RejoinPolicy;
import com.fmi.domain.auth.service.result.AuthenticateResult;
import com.fmi.domain.auth.web.dto.request.SignupRequest;
import com.fmi.domain.user.user.data.User;
import com.fmi.domain.user.user.data.enums.Role;
import com.fmi.domain.user.user.repository.UserRepository;
import com.fmi.domain.user.user.service.UserStatisticsRecorder;
import com.fmi.domain.user.user.service.internal.NicknameValidator;
import com.fmi.global.apiPayload.code.status.ErrorStatus;
import com.fmi.global.apiPayload.exception.GeneralException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
@DisplayName("AuthService")
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private NicknameValidator nicknameValidator;

    @Mock
    private SignupEmailVerificationService signupEmailVerificationService;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private final Clock clock = Clock.fixed(Instant.parse("2026-08-23T03:00:00Z"), ZoneOffset.UTC);

    private final AtomicReference<User> savedUser = new AtomicReference<>();

    @Mock
    private UserStatisticsRecorder userStatisticsRecorder;

    private PasswordValidator passwordValidator;
    private RejoinPolicy rejoinPolicy;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        passwordValidator = new PasswordValidator(passwordEncoder, clock);
        rejoinPolicy = new RejoinPolicy(clock, Set.of());
        authService = new AuthService(
                userRepository,
                userStatisticsRecorder,
                clock,
                passwordEncoder,
                nicknameValidator,
                signupEmailVerificationService,
                passwordValidator,
                rejoinPolicy,
                eventPublisher);
        lenient().when(userRepository.existsByNickname(anyString())).thenReturn(false);
        lenient()
                .when(userRepository.findByEmailIncludingDeletedForUpdate(anyString()))
                .thenReturn(Optional.empty());
        lenient()
                .when(signupEmailVerificationService.isEmailVerified(anyString()))
                .thenReturn(true);
        lenient().when(passwordEncoder.encode(anyString())).thenReturn("encoded-password");
        lenient().when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User user = invocation.getArgument(0);
            savedUser.set(user);
            return user;
        });
    }

    @Nested
    @DisplayName("회원 가입할 때")
    class DescribeSignup {

        @Nested
        @DisplayName("이메일 인증 정보가 있으면")
        class ContextWithEmailVerificationFlag {

            @Test
            @DisplayName("사용자를 저장한 뒤 가입 완료 이벤트를 발행한다")
            void itSavesVerifiedUserAndPublishesSignedUpEvent() {
                // given
                SignupRequest request = signupRequest();

                // when
                User result = authService.signup(request);

                // then
                verify(signupEmailVerificationService).isEmailVerified(request.getEmail());
                InOrder order = inOrder(userRepository, eventPublisher);
                order.verify(userRepository).save(any(User.class));
                ArgumentCaptor<UserSignedUpEvent> eventCaptor = ArgumentCaptor.forClass(UserSignedUpEvent.class);
                order.verify(eventPublisher).publishEvent(eventCaptor.capture());
                assertThat(result).isSameAs(savedUser.get());
                assertThat(savedUser.get())
                        .extracting(User::getEmail, User::getNickname, User::isEmail_verified)
                        .containsExactly(request.getEmail(), request.getNickname(), true);
                assertThat(eventCaptor.getValue())
                        .extracting(UserSignedUpEvent::email, UserSignedUpEvent::nickname)
                        .containsExactly(request.getEmail(), request.getNickname());
            }
        }

        @Nested
        @DisplayName("7일이 지난 탈퇴 계정이면")
        class ContextWithRejoinableAccount {

            @Test
            @DisplayName("기존 사용자 식별자를 유지한 채 새 가입 정보로 재활성화한다")
            void itReactivatesExistingUser() {
                // given
                SignupRequest request = signupRequest();
                User withdrawnUser = User.builder()
                        .id(1L)
                        .email(request.getEmail())
                        .password("old-password")
                        .nickname("탈퇴토끼")
                        .deletedAt(LocalDateTime.of(2026, 8, 1, 12, 0))
                        .withdrawalReason("NOT_USING")
                        .temporaryPassword("temporary-password")
                        .build();
                when(userRepository.findByEmailIncludingDeletedForUpdate(request.getEmail()))
                        .thenReturn(Optional.of(withdrawnUser));

                // when
                User result = authService.signup(request);

                // then
                assertThat(result).isSameAs(withdrawnUser);
                assertThat(withdrawnUser)
                        .extracting(
                                User::getId,
                                User::getPassword,
                                User::getNickname,
                                User::getDeletedAt,
                                User::getWithdrawalReason)
                        .containsExactly(1L, "encoded-password", request.getNickname(), null, null);
                assertThat(withdrawnUser.getTemporaryPassword()).isNull();
            }
        }

        @Nested
        @DisplayName("비밀번호 정책을 만족하지 않으면")
        class ContextWithWeakPassword {

            @Test
            @DisplayName("인코딩과 이메일 인증 확인 없이 기존 약한 비밀번호 예외를 던진다")
            void itThrowsWeakPasswordBeforeEncodingAndVerification() {
                // given
                SignupRequest request = signupRequest();
                request.setPassword("short");

                // when & then
                assertThatThrownBy(() -> authService.signup(request))
                        .isInstanceOfSatisfying(GeneralException.class, exception -> assertThat(exception.getCode())
                                .isEqualTo(ErrorStatus._WEAK_PASSWORD));
                verify(signupEmailVerificationService, never()).isEmailVerified(request.getEmail());
                verify(passwordEncoder, never()).encode(request.getPassword());
                verify(userRepository, never()).save(any(User.class));
                verify(eventPublisher, never()).publishEvent(any());
            }
        }

        @Nested
        @DisplayName("닉네임 정책을 위반하면")
        class ContextWithInvalidNickname {

            @Test
            @DisplayName("사용자를 저장하지 않고 유효하지 않은 닉네임 예외를 던진다")
            void itThrowsInvalidNicknameWithoutSavingUser() {
                SignupRequest request = signupRequest();
                doThrow(new GeneralException(ErrorStatus._INVALID_NICKNAME))
                        .when(nicknameValidator)
                        .validateAvailable(request.getNickname());

                assertThatThrownBy(() -> authService.signup(request))
                        .isInstanceOfSatisfying(GeneralException.class, exception -> assertThat(exception.getCode())
                                .isEqualTo(ErrorStatus._INVALID_NICKNAME));
                verify(userRepository, never()).save(any(User.class));
                verify(eventPublisher, never()).publishEvent(any());
            }
        }

        @Nested
        @DisplayName("닉네임이 중복이면")
        class ContextWithDuplicateNickname {

            @Test
            @DisplayName("사용자를 저장하지 않고 닉네임 중복 예외를 던진다")
            void itThrowsDuplicateNicknameWithoutSavingUser() {
                SignupRequest request = signupRequest();
                doThrow(new GeneralException(ErrorStatus._NICKNAME_DUPLICATED))
                        .when(nicknameValidator)
                        .validateAvailable(request.getNickname());

                assertThatThrownBy(() -> authService.signup(request))
                        .isInstanceOfSatisfying(GeneralException.class, exception -> assertThat(exception.getCode())
                                .isEqualTo(ErrorStatus._NICKNAME_DUPLICATED));
                verify(userRepository, never()).save(any(User.class));
                verify(eventPublisher, never()).publishEvent(any());
            }
        }

        @Nested
        @DisplayName("사용자 저장에 실패하면")
        class ContextWithUserSaveFailure {

            @Test
            @DisplayName("가입 완료 이벤트를 발행하지 않고 예외를 전파한다")
            void itDoesNotPublishSignedUpEventAndPropagatesException() {
                // given
                SignupRequest request = signupRequest();
                when(userRepository.save(any(User.class))).thenThrow(new IllegalStateException("database unavailable"));

                // when & then
                assertThatThrownBy(() -> authService.signup(request))
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessage("database unavailable");
                verify(eventPublisher, never()).publishEvent(any());
            }
        }
    }

    @Nested
    @DisplayName("관리자 회원 가입할 때")
    class DescribeAdminSignup {

        @Nested
        @DisplayName("유효한 가입 요청이면")
        class ContextWithValidSignupRequest {

            @Test
            @DisplayName("관리자 상태의 사용자를 저장한다")
            void itSavesAdminUser() {
                // given
                AdminSignupRequest request = adminSignupRequest();

                // when
                authService.adminSignup(request);

                // then
                assertThat(savedUser.get())
                        .extracting(User::getEmail, User::getNickname, User::getPassword, User::getRole)
                        .containsExactly(request.getEmail(), request.getNickname(), "encoded-password", Role.ADMIN);
                assertThat(savedUser.get().isPrivacyPolicyAgreed()).isFalse();
                assertThat(savedUser.get().isTermsOfServiceAgreed()).isFalse();
                assertThat(savedUser.get().isContentPolicyAgreed()).isFalse();
                assertThat(savedUser.get().isMarketingConsent()).isFalse();
            }
        }

        @Nested
        @DisplayName("비밀번호 정책을 만족하지 않으면")
        class ContextWithWeakPassword {

            @Test
            @DisplayName("인코딩과 저장 없이 기존 약한 비밀번호 예외를 던진다")
            void itThrowsWeakPasswordBeforeEncodingAndSaving() {
                // given
                AdminSignupRequest request = adminSignupRequest();
                request.setPassword("short");

                // when & then
                assertThatThrownBy(() -> authService.adminSignup(request))
                        .isInstanceOfSatisfying(GeneralException.class, exception -> assertThat(exception.getCode())
                                .isEqualTo(ErrorStatus._WEAK_PASSWORD));
                verify(passwordEncoder, never()).encode(request.getPassword());
                verify(userRepository, never()).save(any(User.class));
            }
        }
    }

    @Nested
    @DisplayName("로그인을 인증할 때")
    class DescribeAuthenticate {

        @Nested
        @DisplayName("임시 비밀번호가 만료되고 원래 비밀번호가 일치하면")
        class ContextWithExpiredTemporaryPasswordAndMatchingOriginalPassword {

            @Test
            @DisplayName("일반 인증 결과를 반환한다")
            void itReturnsStandardAuthentication() {
                // given
                String email = "member@finditem.kr";
                User user = expiredTemporaryPasswordUser();
                when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));
                lenient()
                        .when(passwordEncoder.matches("original-password", "original-password-hash"))
                        .thenReturn(true);

                // when
                AuthenticateResult result = authService.authenticate(email, "original-password");

                // then
                assertThat(result.user()).isSameAs(user);
                assertThat(result.isTemporaryPassword()).isFalse();
            }
        }

        @Nested
        @DisplayName("임시 비밀번호가 만료된 상태에서 임시 비밀번호를 입력하면")
        class ContextWithExpiredTemporaryPasswordAndTemporaryPassword {

            @Test
            @DisplayName("유효하지 않은 자격 증명 예외를 던진다")
            void itThrowsInvalidCredentials() {
                // given
                String email = "member@finditem.kr";
                User user = expiredTemporaryPasswordUser();
                when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));
                lenient()
                        .when(passwordEncoder.matches("temporary-password", "temporary-password-hash"))
                        .thenReturn(true);

                // when & then
                assertThatThrownBy(() -> authService.authenticate(email, "temporary-password"))
                        .isInstanceOfSatisfying(GeneralException.class, exception -> assertThat(exception.getCode())
                                .isEqualTo(ErrorStatus._INVALID_CREDENTIALS));
            }
        }

        @Nested
        @DisplayName("유효한 임시 비밀번호를 처음 입력하면")
        class ContextWithUnusedTemporaryPassword {

            @Test
            @DisplayName("임시 비밀번호 로그인 결과를 반환하고 사용 표시를 저장한다")
            void itMarksTemporaryPasswordUsed() {
                // given
                String email = "member@finditem.kr";
                User user = activeTemporaryPasswordUser(false);
                when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));
                when(passwordEncoder.matches("temporary-password", "temporary-password-hash"))
                        .thenReturn(true);

                // when
                AuthenticateResult result = authService.authenticate(email, "temporary-password");

                // then
                assertThat(result.isTemporaryPassword()).isTrue();
                assertThat(user.isTemporaryPasswordUsed()).isTrue();
                verify(userRepository).save(user);
            }
        }

        @Nested
        @DisplayName("이미 로그인에 쓴 임시 비밀번호를 다시 입력하면")
        class ContextWithUsedTemporaryPassword {

            @Test
            @DisplayName("유효하지 않은 자격 증명 예외를 던진다")
            void itThrowsInvalidCredentials() {
                // given
                String email = "member@finditem.kr";
                User user = activeTemporaryPasswordUser(true);
                when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));
                when(passwordEncoder.matches("temporary-password", "original-password-hash"))
                        .thenReturn(false);

                // when & then
                assertThatThrownBy(() -> authService.authenticate(email, "temporary-password"))
                        .isInstanceOfSatisfying(GeneralException.class, exception -> assertThat(exception.getCode())
                                .isEqualTo(ErrorStatus._INVALID_CREDENTIALS));
                verify(userRepository, never()).save(user);
            }
        }

        @Nested
        @DisplayName("임시 비밀번호 발급 뒤 원래 비밀번호를 입력하면")
        class ContextWithOriginalPasswordWhileTemporaryActive {

            @Test
            @DisplayName("일반 인증 결과를 반환하고 임시 비밀번호의 사용 표시를 바꾸지 않는다")
            void itKeepsTemporaryPasswordUnused() {
                // given
                String email = "member@finditem.kr";
                User user = activeTemporaryPasswordUser(false);
                when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));
                when(passwordEncoder.matches("original-password", "temporary-password-hash"))
                        .thenReturn(false);
                when(passwordEncoder.matches("original-password", "original-password-hash"))
                        .thenReturn(true);

                // when
                AuthenticateResult result = authService.authenticate(email, "original-password");

                // then
                assertThat(result.isTemporaryPassword()).isFalse();
                assertThat(user.isTemporaryPasswordUsed()).isFalse();
                verify(userRepository, never()).save(user);
            }
        }
    }

    private SignupRequest signupRequest() {
        SignupRequest request = new SignupRequest();
        request.setEmail("member@finditem.kr");
        request.setPassword("Password1!");
        request.setNickname("찾아줘토끼1");
        request.setPrivacyPolicyAgreed(true);
        request.setTermsOfServiceAgreed(true);
        request.setContentPolicyAgreed(false);
        request.setMarketingConsent(false);
        return request;
    }

    private AdminSignupRequest adminSignupRequest() {
        AdminSignupRequest request = new AdminSignupRequest();
        request.setEmail("admin@finditem.kr");
        request.setNickname("운영토끼");
        request.setPassword("Password1!");
        request.setEmailVerified(true);
        return request;
    }

    private User activeTemporaryPasswordUser(boolean used) {
        return User.builder()
                .password("temporary-password-hash")
                .originalPassword("original-password-hash")
                .temporaryPassword("temporary-password-hash")
                .temporaryPasswordExpiresAt(LocalDateTime.now(clock).plusMinutes(30))
                .temporaryPasswordUsed(used)
                .build();
    }

    private User expiredTemporaryPasswordUser() {
        return User.builder()
                .password("temporary-password-hash")
                .originalPassword("original-password-hash")
                .temporaryPassword("temporary-password-hash")
                .temporaryPasswordExpiresAt(LocalDateTime.of(2016, 8, 23, 3, 0))
                .build();
    }
}
