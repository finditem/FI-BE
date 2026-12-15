package com.fmi.domain.user.user.data;

import com.fmi.domain.auth.data.enums.WithdrawalReason;
import com.fmi.domain.user.user.data.enums.LanguageCode;
import com.fmi.domain.user.user.data.enums.Role;
import com.fmi.global.apiPayload.code.status.ErrorStatus;
import com.fmi.global.apiPayload.exception.GeneralException;
import jakarta.persistence.*;
import jakarta.validation.constraints.Email;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;
import lombok.*;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

@Entity
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@EntityListeners(AuditingEntityListener.class)
@Table(name = "users")
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "nickname", nullable = false, unique = true)
    private String nickname;

    @Email @Column(name = "email", nullable = false, unique = true)
    private String email;

    @Column(name = "email_verified", nullable = false)
    private boolean email_verified;

    @Enumerated(EnumType.STRING) // 여기서 STRING으로 매핑
    @Column(name = "role", nullable = false)
    private Role role;

    @Column(name = "password", nullable = false)
    private String password;

    @Column(name = "original_password")
    private String originalPassword; // 임시 비밀번호 발급 시 원래 비밀번호 보관

    @Column(name = "temporary_password")
    private String temporaryPassword; // 임시 비밀번호 (해시값)

    @Column(name = "temporary_password_expires_at")
    private LocalDateTime temporaryPasswordExpiresAt; // 임시 비밀번호 만료 시간

    @Column(name = "temporary_password_used", nullable = false)
    private boolean temporaryPasswordUsed; // 임시 비밀번호로 로그인했는지 여부

    @Column(name = "profile_img", length = 1000)
    private String profile_img;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    @Column(name = "withdrawal_reason", length = 200)
    private String withdrawalReason; // 탈퇴 사유 (콤마 구분, 최대 3개)

    @Column(name = "withdrawal_other_reason", columnDefinition = "TEXT")
    private String withdrawalOtherReason; // 탈퇴 사유 기타 (reason에 OTHER가 포함된 경우)

    @Enumerated(EnumType.STRING)
    @Builder.Default
    @Column(name = "preferred_language", nullable = false)
    private LanguageCode preferredLanguage = LanguageCode.KO; // 선호 언어 (기본값은 한국어(KO))

    private boolean privacyPolicyAgreed; // 개인정보 처리방침 동의
    private boolean termsOfServiceAgreed; // 이용약관 동의
    private boolean contentPolicyAgreed; // 콘텐츠 활용 동의
    private boolean marketingConsent; // 마케팅 수신 동의

    public boolean isStatisticsMember() {
        return role == Role.USER && deletedAt == null && privacyPolicyAgreed && termsOfServiceAgreed;
    }

    public void updateUserInfo(String email) {
        if (email != null) {
            this.email = email;
        }
    }

    public void issueTemporaryPassword(String encodedPassword, LocalDateTime expiresAt, LocalDateTime now) {
        if (originalPassword == null) {
            originalPassword = password;
        }
        temporaryPassword = encodedPassword;
        temporaryPasswordExpiresAt = expiresAt;
        temporaryPasswordUsed = false;
        password = encodedPassword;
        updatedAt = now;
    }

    public boolean restoreExpiredTemporaryPassword(LocalDateTime now) {
        if (!hasExpiredTemporaryPassword(now)) {
            return false;
        }

        if (originalPassword != null) {
            password = originalPassword;
        }
        originalPassword = null;
        temporaryPassword = null;
        temporaryPasswordExpiresAt = null;
        temporaryPasswordUsed = false;
        updatedAt = now;
        return true;
    }

    public boolean hasActiveTemporaryPassword(LocalDateTime now) {
        return temporaryPassword != null
                && temporaryPasswordExpiresAt != null
                && now.isBefore(temporaryPasswordExpiresAt);
    }

    public boolean canLoginWithTemporaryPassword(LocalDateTime now) {
        return hasActiveTemporaryPassword(now) && !temporaryPasswordUsed;
    }

    public void markTemporaryPasswordUsed() {
        temporaryPasswordUsed = true;
    }

    public boolean hasExpiredTemporaryPassword(LocalDateTime now) {
        return temporaryPasswordExpiresAt != null && !now.isBefore(temporaryPasswordExpiresAt);
    }

    public void changePassword(String encodedPassword, LocalDateTime now) {
        password = encodedPassword;
        originalPassword = null;
        temporaryPassword = null;
        temporaryPasswordExpiresAt = null;
        temporaryPasswordUsed = false;
        updatedAt = now;
    }

    public void agreeTerms(
            boolean privacyPolicyAgreed,
            boolean termsOfServiceAgreed,
            boolean contentPolicyAgreed,
            boolean marketingConsent) {
        this.privacyPolicyAgreed = privacyPolicyAgreed;
        this.termsOfServiceAgreed = termsOfServiceAgreed;
        this.contentPolicyAgreed = contentPolicyAgreed;
        this.marketingConsent = marketingConsent;
    }

    public void markEmailVerified() {
        email_verified = true;
    }

    public void changeNickname(String nickname, LocalDateTime now) {
        this.nickname = nickname;
        updatedAt = now;
    }

    public void changePreferredLanguage(LanguageCode preferredLanguage, LocalDateTime now) {
        if (preferredLanguage == null) {
            throw new GeneralException(ErrorStatus._PREFERRED_LANGUAGE_REQUIRED);
        }
        this.preferredLanguage = preferredLanguage;
        updatedAt = now;
    }

    public void changeProfileImage(String profileImage, LocalDateTime now) {
        profile_img = profileImage;
        updatedAt = now;
    }

    public void removeProfileImage(LocalDateTime now) {
        profile_img = null;
        updatedAt = now;
    }

    public void recordProfileUpdate(LocalDateTime now) {
        updatedAt = now;
    }

    public void withdraw(List<WithdrawalReason> reasons, String otherReason, LocalDateTime now) {
        withdrawalReason = reasons.stream().map(Enum::name).collect(Collectors.joining(","));
        withdrawalOtherReason = reasons.contains(WithdrawalReason.OTHER) ? otherReason : null;
        deletedAt = now;
    }

    public void reactivateForSocialLogin() {
        deletedAt = null;
        privacyPolicyAgreed = false;
        termsOfServiceAgreed = false;
        contentPolicyAgreed = false;
        marketingConsent = false;
        withdrawalReason = null;
        withdrawalOtherReason = null;
    }

    public void reactivateForSignup(
            String encodedPassword,
            String nickname,
            Role role,
            boolean privacyPolicyAgreed,
            boolean termsOfServiceAgreed,
            boolean contentPolicyAgreed,
            boolean marketingConsent) {
        deletedAt = null;
        password = encodedPassword;
        originalPassword = null;
        temporaryPassword = null;
        temporaryPasswordExpiresAt = null;
        this.nickname = nickname;
        this.role = role;
        email_verified = true;
        profile_img = "";
        preferredLanguage = LanguageCode.KO;
        this.privacyPolicyAgreed = privacyPolicyAgreed;
        this.termsOfServiceAgreed = termsOfServiceAgreed;
        this.contentPolicyAgreed = contentPolicyAgreed;
        this.marketingConsent = marketingConsent;
        withdrawalReason = null;
        withdrawalOtherReason = null;
    }
}
