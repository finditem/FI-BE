-- 사용자 1,000명. VU는 앞의 100명(lt1 ~ lt100)으로 로그인한다.
INSERT INTO users (
    id, email, nickname, password, role, email_verified, preferred_language,
    marketing_consent, privacy_policy_agreed, terms_of_service_agreed, content_policy_agreed,
    created_at, updated_at
)
SELECT
    n, CONCAT('lt', n, '@loadtest.invalid'), CONCAT('lt-user-', n), @password_hash, 'USER', 1, 'KO',
    0, 1, 1, 1,
    @now, @now
FROM lt_seq
WHERE n <= 1000;
