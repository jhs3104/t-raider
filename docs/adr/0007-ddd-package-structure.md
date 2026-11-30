# 0007. DDD 패키지 구조 (A: 앱 하나 안에서 컨텍스트별 패키지)

## 상태

승인됨 (2026-11-07, 사용자 결정)

모듈 구성은 ADR-0010에서 계층별 Gradle 모듈로 바뀌었다. 이 문서의 패키지 구조와 경계 규칙은 그대로 쓴다.

영역 안 웹 입구 계층의 이름(`ui`)과 그 안의 나눔은 ADR-0026으로 대체됐다(2026-11-30).

## 맥락

- 코드 구조 선택지는 A(앱 하나 안에서 업무 영역별 패키지)와 B(영역마다 Gradle 모듈)였다.
- 사용자가 공부한 DDD 예제(`study/ddd`, `com.myshop`)가 A와 같은 구조라 설명하기 쉽다.
- 경계는 말로만이 아니라 도구로 강제되는 것이 좋다.
- 공부한 예제는 도메인 클래스에 JPA 애노테이션을 바로 붙인다.

## 결정

- A를 고른다. 패키지 루트는 `com.traid`이고 컨텍스트는 `common`, `market`, `news`, `judgment`, `insight`, `evaluation`, `account`다. 기술 지원 코드는 `com.traid.support`에 둔다.
- 각 영역 안은 `command/domain`, `command/application`, `query`, `infra`, `ui`로 나눈다. 의존 방향은 `ui → application → domain ← infra`다.
- `command/domain`은 `org.springframework`, `jakarta.persistence`, 다른 컨텍스트의 패키지를 import하지 않는다.
- 컨텍스트 사이에서는 다른 컨텍스트의 `query` 패키지나 도메인 이벤트만 쓴다. 다른 컨텍스트의 `command` 패키지는 import하지 않는다.
- `query` 패키지가 내놓는 타입은 JDK·Kotlin 타입, `common` 타입, 같은 `query` 패키지의 타입뿐이다. 도메인 enum은 `...View` 타입으로 옮겨서 내놓는다. 소비하는 쪽도 다른 컨텍스트의 도메인 enum을 쓰지 않고 자기 enum을 정의한다.
- 도메인 모델과 JPA 엔티티를 분리한다. 도메인은 순수 Kotlin이고 엔티티와 변환 코드는 `infra`에 둔다.
- 경계는 ArchUnit 테스트로 빌드할 때 검사하고, Claude Code 훅으로 편집할 때 한 번 더 막는다.

## 결과

- 사용자가 아는 구조라서 설명하기 쉽고, 모듈 분리(B)보다 빌드 설정이 단순하다.
- 같은 모듈 안이라 컴파일러는 경계 위반을 막지 못한다. ArchUnit과 훅이 그 역할을 한다.
- 도메인을 순수하게 두면 단위 테스트가 쉽고 JPA 제약이 도메인으로 번지지 않는다. 대신 엔티티와 도메인 사이 변환 코드가 늘어난다.
- 영역마다 인터페이스와 `...View` 타입이 늘어난다. 영역 사이 결합을 낮추는 대가로 받아들인다.
- 2단계 매매 엔진은 별도 프로그램이라 `trading/`은 engine 안에 둔다(ADR-0002).
