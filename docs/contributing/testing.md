# 테스트 코드 컨벤션

컨벤션 예외와 변경은 팀 논의 후 적용합니다. 테스트는 동작 명세로 작성하고 저장소 연동은 실제 저장소로 검증합니다.

## 테스트 범위

테스트 대상의 책임과 외부 의존성에 따라 테스트 방식을 정합니다. 같은 동작을 단위 테스트와 통합 테스트에서 중복으로 검증하지 않습니다.

| 대상 | 테스트 방식 | 검증 범위 |
| --- | --- | --- |
| 도메인 Entity, Value Object, 도메인 정책, 순수 로직 | 단위 테스트 | 상태 전이, 정책, 계산, 예외 |
| Usecase Service, Repository | Testcontainers 통합 테스트 | 트랜잭션, JPA 연관관계, MySQL, Redis, S3 |
| 외부 HTTP 연동 | WireMock 통합 테스트 | 요청 형식, 응답 변환, 오류 처리 |
| Web | 보안, 쿠키 테스트 | 인증, 인가 실패, 쿠키 발급, 갱신, 만료 |

Usecase Service는 Mockito 단위 테스트로 작성하지 않습니다. Spring context에서 실제 bean을 조립하고 Testcontainers와 WireMock으로 유스케이스 전체 흐름을 검증합니다.

Web 테스트는 보안과 쿠키 계약만 검증합니다. DTO 바인딩, Bean Validation, 성공, 실패 응답 body 형식은 검증하지 않습니다.

## 테스트 설정

통합 테스트 설정은 `src/test/resources/application-test.yml`에서 관리합니다. 통합 테스트는 `test` 프로필로 실행합니다.

통합 테스트가 상속하는 `IntegrationTestSupport`는 MySQL, Redis, S3 호환 컨테이너를 JVM에서 하나씩만 띄워 공유합니다. Spring context마다 컨테이너를 띄우면 Docker 메모리가 부족해집니다. context 사이의 격리는 MySQL은 context마다 새로 만드는 데이터베이스, Redis는 context마다 다른 DB 번호로 나눕니다.

통합 테스트는 빈 MySQL 데이터베이스에 Flyway migration을 적용하고 `ddl-auto=validate`로 전체 Entity 매핑을 검증한 뒤 실행합니다. `./gradlew test`에 스키마 정합성 검증을 포함하며, HTTP와 WebSocket 회귀 테스트도 같은 설정을 사용합니다.

애플리케이션 설정 항목을 추가하거나 삭제할 때는 `application-local.yml`과 `application-test.yml`을 함께 확인합니다. 포트, 로깅, 데이터베이스 초기화 방식처럼 환경마다 다른 동작이 필요한 값은 테스트 환경에 맞게 설정합니다.

인증 정보와 외부 서비스 설정에는 실제 값을 사용하지 않습니다. `test-` 접두사를 붙인 임의 값처럼 운영 환경에서 사용할 수 없는 테스트 전용 값을 입력합니다. 외부 HTTP 연동 주소는 WireMock 서버를 가리키도록 설정합니다.

## 테스트 패키지

테스트는 대상 코드와 같은 패키지에 둡니다.

```text
src/main/java/com/fmi/
└── domain/auth/service/
    └── AuthService.java

src/test/java/com/fmi/
└── domain/auth/service/
    └── AuthServiceTest.java
```

테스트 클래스 이름은 `<대상 클래스>Test`로 작성합니다. 하나의 클래스에서 여러 동작을 검증할 때는 `@Nested`로 구분합니다. 동작마다 테스트 클래스를 나누지 않습니다.

## fixture와 mock

Instancio는 도메인 Entity와 DTO의 기본 fixture를 생성합니다. 테스트 결과에 영향을 주는 예외 조건, 경계값, 권한, 상태값은 테스트 코드에서 직접 지정합니다.

```java
User user = Instancio.of(User.class)
        .set(field(User::getEmail), "member@finditem.kr")
        .set(field(User::getPreferredLanguage), LanguageCode.EN)
        .create();
```

fixture는 테스트 본문에서 생성합니다. 공통 Fixture 클래스, Object Mother와 `private` helper는 만들지 않습니다.

Mockito는 단위 테스트의 JVM 내부 협력 객체만 대체합니다. Usecase Service와 Repository 통합 테스트의 Repository, Redis, S3는 Mockito로 대체하지 않습니다. 외부 HTTP 연동은 WireMock으로 대체합니다.

Mockito 단위 테스트 구성은 아래 예시를 따릅니다. 생성자 호출과 `@InjectMocks`를 섞지 않습니다.

```java
@ExtendWith(MockitoExtension.class)
class PasswordValidatorTest {

    @Mock
    private PasswordEncoder passwordEncoder;

    @InjectMocks
    private PasswordValidator passwordValidator;
}
```

## 테스트 구조

테스트 클래스는 대상 클래스를 나타냅니다. `@Nested`와 `@DisplayName`은 Describe–Context–It(DCI) 순서로 동작, 조건, 기대 결과를 표현합니다.

| 단계 | Java 이름 | `@DisplayName` |
| --- | --- | --- |
| 테스트 클래스 | `<SUT>Test` | `<SUT>` |
| Describe | `Describe<동작>` | `<동작>할 때` |
| Context | `Context<조건>` | `<조건>이면` 또는 `<조건>일 때` |
| It | `it<기대결과>` | `<기대 결과>한다` |

Java 식별자는 `PascalCase`와 `camelCase`를 사용합니다. `@DisplayName`은 한국어로 작성하고 대상, 조건, 결과를 생략하지 않습니다.

조건에 따라 결과가 다르면 Context를 나눕니다. 조건이 없는 단일 시나리오는 Describe 아래에 It을 바로 작성합니다.

```java
@DisplayName("AuthService")
class AuthServiceTest {

    @Nested
    @DisplayName("회원 가입할 때")
    class DescribeSignup {

        @Nested
        @DisplayName("이메일 인증 정보가 있으면")
        class ContextWithEmailVerification {

            @Test
            @DisplayName("인증 정보를 소비한 뒤 사용자를 저장한다")
            void itSavesVerifiedUserAfterConsumingVerification() {
                // given
                // when
                // then
            }
        }
    }
}
```

`성공`, `실패`, `정상 동작`, `테스트`처럼 결과를 알 수 없는 이름은 사용하지 않습니다. 예외는 예외 이름 또는 오류 코드를, 외부 효과는 호출 대상과 결과를 이름에 적습니다.

## 검증 기준

- 테스트 하나는 하나의 핵심 시나리오를 검증합니다.
- 결과값 assertion은 시나리오의 핵심 결과를 검증합니다.
- mock 검증은 외부 효과, 호출 금지, 호출 순서처럼 동작 계약에 의미가 있을 때만 작성합니다.
- 구현 세부 사항을 복제해 검증하지 않습니다.
- 시간, 난수, 현재 사용자처럼 변하는 입력은 고정하거나 주입합니다.

## 테스트를 고르는 세 가지 질문

[테스트 범위](#테스트-범위) 안에서 위험을 관찰할 수 있는 가장 작은 범위를 선택합니다.

- 검증 대상, 함께 실행할 의존성과 방지할 위험을 적습니다.
- 목적을 확인합니다: 구현 확인, 회귀 방지, 동작 명세, 설계 검토 또는 업무 설명.

| 검증할 위험 | 우선 선택 | 관찰할 결과 |
| --- | --- | --- |
| 순수한 정책, 계산, 상태 전이 | 도메인 단위 테스트 | 허용, 거절, 경계값과 상태 |
| 유스케이스의 주요 흐름 | Spring context와 필요한 Testcontainers를 포함한 통합 테스트 | 실제 저장 결과와 외부 효과 |
| transaction commit과 rollback | 실제 MySQL transaction 통합 테스트 | 실패 후 남은 DB 상태 |
| JPA 매핑, QueryDSL 조건, DB 제약 | 실제 MySQL Testcontainers 테스트 | 실행 결과, 매핑과 정합성 |
| 동시성, 잠금, 격리 | 병렬 요청을 포함한 실제 DB 테스트 | 경합 후 최종 상태 |
| 외부 HTTP 응답과 오류 변환 | WireMock 통합 테스트 | 요청, 응답과 실패 처리 |
| Web 보안과 쿠키 | Web 보안 테스트 | 인증, 인가와 쿠키 계약 |

Mock 호출 횟수만으로 DB commit, rollback, JPA flush, QueryDSL 결과나 외부 시스템의 실제 계약을 증명했다고 쓰지 않습니다. 반대로 이미 순수 정책 테스트가 설명한 모든 입력 조합을 통합 테스트에서 반복하지 않습니다.

## 생성 검증과 객체 생성 테스트

[Entity 생성 절차](../architecture/domain-boundaries.md#생성-검증과-객체-생성)에 따라 검증 책임과 생성 경로를 나눠 확인합니다.

- Validator의 권한, 중복, 상태 등 생성 업무 조건은 단위 테스트로 검증합니다. 허용, 거절과 경계값을 확인하고 일반 게시와 임시저장처럼 조건이 다른 경로를 구분합니다.
- Bean Validation을 통과한 입력과 non-null 내부 인자에 대한 중복 검사를 Validator 테스트에 요구하지 않습니다.
- Converter는 검증된 입력의 필드 매핑과 초기 상태를 확인합니다. Validator의 거절 조건을 Converter나 Entity 생성자 테스트에서 반복하지 않습니다.
- Service 통합 테스트에서는 검증 실패 시 저장과 외부 효과가 발생하지 않는지 확인합니다. 검증 성공 시 Converter로 생성한 Entity의 저장 결과를 확인합니다.
- 새로운 생성 경로가 해당 Validator와 Converter를 거치는지 확인합니다. 단위 테스트에서 확인한 모든 입력 조합을 Service 통합 테스트에서 반복하지 않습니다.

상태 변경 검증과 VO 자체 검증의 위치는 별도 논의 대상입니다. 이 생성 정책을 근거로 해당 검증을 옮기거나 기존 회귀 테스트를 제거하지 않습니다. 순수 Policy의 판단은 필요한 객체와 값을 직접 전달해 검증합니다.

## 정책 테스트는 결정 경계를 보여줍니다

정책 테스트는 경계값, 상태 조합과 거절 이유를 검증합니다. 기준값은 [업무 정책](../policies/overview.md)과 구현에서 확인합니다.

```java
@DisplayName("PasswordPolicy")
class PasswordPolicyTest {

    @Nested
    @DisplayName("비밀번호를 검증할 때")
    class DescribeValidate {

        @Test
        @DisplayName("허용되는 최소 길이면 통과한다")
        void itAcceptsMinimumLength() {
            // given: 정책에서 확인한 최소 길이의 비밀번호
            // when: 정책을 검증한다
            // then: 예외 없이 통과한다
        }

        @Nested
        @DisplayName("최소 길이보다 짧으면")
        class ContextBelowMinimumLength {

            @Test
            @DisplayName("약한 비밀번호 오류를 반환한다")
            void itRejectsBelowMinimumLength() {
                // given: 최소 길이보다 1 짧은 비밀번호
                // when: 정책을 검증한다
                // then: 정해진 오류를 확인한다
            }
        }
    }
}
```

가상 예시이며 최소 길이는 정의하지 않습니다. 구현 사례는 [`PasswordPolicyTest`](../../src/test/java/com/fmi/domain/user/user/data/PasswordPolicyTest.java)와 [`PostValidatorTest`](../../src/test/java/com/fmi/domain/post/post/service/internal/PostValidatorTest.java)에서 확인합니다. 정책과 QueryDSL 조건이 같은 규칙을 표현한다면 동일한 경계값과 상태 조합을 단위 테스트와 MySQL 통합 테스트에서 각각 관찰합니다. 조회 조건의 작성 기준은 [Persistence](../architecture/persistence.md)를 따릅니다.

## 유스케이스 테스트는 절차와 결과를 보여줍니다

- Given, When, Then에 핵심 입력, 실행과 관찰 가능한 결과를 직접 드러냅니다.
- `when`에서 검증 대상 행동을 한 번 실행합니다.
- 하나의 업무 결과에 필요한 assertion은 함께 둡니다. 독립된 정책과 실패 이유는 Context와 It로 나눕니다.

| 순서 | 시나리오 | 직접 확인할 결과 |
| --- | --- | --- |
| 1 | 유효한 요청 | 저장된 Entity와 반환 결과 |
| 2 | 업무 조건 위반 | 오류와 저장되지 않은 상태 |
| 3 | 저장 실패 | 뒤따르는 이벤트 또는 알림의 미발행 |
| 4 | 외부 연동 실패 | transaction 결과와 이미 발생한 외부 효과 |
| 5 | 중복 또는 동시 요청 | DB 제약과 최종 데이터 상태 |

실제 사례: [`PlaceServiceTest`](../../src/test/java/com/fmi/domain/place/service/PlaceServiceTest.java).

```java
// given
PlaceUpsertCommand command = new PlaceUpsertCommand(
        "성수 카페", "서울 성동구", 37.54, 127.05, "성수역", 320, PlaceType.CAFE,
        null, null, schedules);

// when
Long placeId = placeService.create(
        command, new MockMultipartFile("thumbnail", "thumbnail.png", "image/png", PNG_IMAGE));

// then
Place place = placeRepository.findById(placeId).orElseThrow();
String thumbnailUrl = place.getThumbnailUrl();
String thumbnailKey = thumbnailUrl.substring(thumbnailUrl.indexOf("/test-bucket/") + "/test-bucket/".length());
assertThat(s3Client.listObjectsV2(request -> request.bucket("test-bucket").prefix(thumbnailKey)).contents())
        .hasSize(1);
assertThat(placeBusinessHourRepository.findAllByPlaceId(placeId)).hasSize(7);
```

발췌에서 `schedules` 준비는 생략했습니다. MySQL 저장 결과와 S3 컨테이너에 저장된 객체를 함께 검증합니다.

레거시 사례: [`AuthServiceTest`](../../src/test/java/com/fmi/domain/auth/service/AuthServiceTest.java)는 Repository를 mock으로 대체하므로 DB 저장, 제약과 rollback을 검증하지 않습니다. 새 테스트는 [테스트 범위](#테스트-범위)를 따릅니다.

## 정기 작업과 이벤트 검증

[Scheduler, Listener와 Event](../architecture/domain-boundaries.md#scheduler-listener와-event)에서 정한 작업별 트랜잭션과 실패 계약을 검증합니다.

- 정기 작업은 고정한 `Clock`으로 처리 대상의 기준 시각과 경계값을 검증합니다. 실제 실행 주기가 지나기를 기다리는 방식으로 업무 동작을 검증하지 않습니다.
- 중복 실행과 재실행, 개별 처리 실패와 전체 실패 후 남은 DB 상태와 외부 효과를 확인합니다. 묶음별 트랜잭션은 앞선 묶음의 커밋과 실패한 묶음의 rollback을 구분합니다.
- 같은 트랜잭션으로 처리하는 DB 변경은 후속 처리 실패 시 함께 rollback되는지 실제 MySQL로 확인합니다.
- `AFTER_COMMIT` 처리는 발행 트랜잭션을 실제 커밋하여 실행 결과를 확인하고, rollback 시 후속 작업이 실행되지 않는지 검증합니다. 테스트 종료 시 자동 rollback만으로 커밋 후 동작을 검증하지 않습니다.
- 커밋 후 DB 변경은 수신 Service의 별도 트랜잭션에서 저장되는지 확인합니다. 후속 작업 실패 시 발행 측의 커밋 상태와 재처리 결과를 구분하여 검증합니다.
- 비동기 처리는 완료를 명시적으로 기다려 결과를 확인합니다. 전달 보장을 위한 저장과 재처리를 도입한 작업은 유실 방지와 중복 처리 결과를 검증합니다.

## 이름과 Given, When, Then

DCI 이름은 [테스트 구조](#테스트-구조)를 따릅니다. 새 정책과 주요 유스케이스의 이름은 사람이 검토합니다. 확정된 이름을 같은 뜻으로 재사용할 때는 다시 승인받지 않습니다.

- 본문에 `// given`, `// when`, `// then`을 표시합니다.
- 예외는 `when`에서 포착하고 `then`에서 오류와 부수 효과를 확인합니다.
- Instancio와 fixture는 [fixture와 mock](#fixture와-mock)을 따릅니다. 경계값, 상태, 시간과 식별자는 본문에 명시합니다.

## 작성 전 확인

- 검증 대상과 가장 위험한 실패를 한 문장으로 설명할 수 있습니까?
- 선택한 테스트에서 실제로 그 결과를 관찰할 수 있습니까?
- 정책의 허용과 거절 경계가 드러납니까?
- 유스케이스의 DB 변경, transaction, 외부 효과와 실패 뒤 상태가 드러납니까?
- DCI 이름과 `DisplayName`이 구현 방식 대신 업무 결과를 설명합니까?
- Given, When, Then에서 핵심 입력과 결과를 바로 찾을 수 있습니까?
- mock 검증을 실제 저장소나 외부 계약의 증거로 잘못 해석하지 않았습니까?

## 팀 논의가 필요한 규칙

다음 항목을 결정하거나 변경하기 전에 팀원과 논의합니다.

- Instancio가 JPA 연관관계까지 자동 생성할 때 허용할 깊이와 제외 기준
