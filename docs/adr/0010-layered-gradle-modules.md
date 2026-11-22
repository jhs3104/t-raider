# 0010. 계층별 Gradle 모듈로 나눈다 (domain, application, infra, app)

## 상태

승인됨 (2026-11-08, 사용자 결정). ADR-0007의 "앱 하나, 모듈 하나"를 바꾼다. 패키지 구조와 경계 규칙은 ADR-0007 그대로다.

## 맥락

- 지금까지는 `app` 모듈 하나에 모든 코드가 있었다. 도메인이 Spring·JPA를 모르게 하는 규칙은 ArchUnit 테스트와 편집 훅이 지켰지만, 컴파일러는 위반을 막지 못했다.
- 저장소 첫 화면에서 계층이 보이면 읽는 사람이 구조를 빨리 잡는다.
- 사용자가 실무에서 쓰는 구조가 계층별 모듈이라 설명하고 유지하기 쉽다.
- 2단계에는 매매 엔진(engine)을 별도 프로그램으로 붙인다(ADR-0002). engine은 도메인 규칙과 값 객체를 같이 쓰되 app의 웹·수집 코드는 몰라야 한다.
- 선택지는 계층별 모듈(4개)과 영역별 모듈(market, news 등 영역마다 하나)이었다.

## 결정

- 모듈은 `domain`, `application`, `infra`, `app` 넷이다. 의존 방향은 `app → infra → application → domain`이다.
  - `domain`: `com.traid.common`과 각 영역의 `command.domain`. 의존성은 Kotlin 표준 라이브러리뿐이다.
  - `application`: 각 영역의 `command.application`과 `query`. domain과 slf4j-api만 안다.
  - `infra`: 각 영역의 `infra`, `com.traid.support`의 기술 코드, Flyway 마이그레이션과 설정 파일(index-members, themes.yml 등).
  - `app`: Spring Boot 진입점, `com.traid.support.web`, `application*.yml`. Spring Boot 플러그인은 여기에만 둔다.
- 영역은 모듈이 아니라 각 모듈 안의 패키지로 둔다. 영역별 모듈은 6개 영역 × 계층만큼 모듈이 늘고, 영역 사이 `query` 의존이 모듈 의존 그래프로 얽힌다. 1인 프로젝트에서 그 설정 비용이 얻는 것보다 크다.
- application이 쓰던 `TraidProperties`(Spring `@ConfigurationProperties`)는 infra에 남기고, 유스케이스는 필요한 값(조회 기간 등)만 생성자로 받는다.
- Spring 컨텍스트를 띄우는 테스트는 진입점과 `application.yml`이 있는 app 모듈에 둔다. 여러 모듈이 쓰는 테스트 도우미는 application의 `testFixtures`에 둔다.
- 패키지 이름, API JSON, DB 스키마, 동작은 바꾸지 않는다.

## 결과

- domain과 application이 Spring·JPA를 import하면 컴파일이 실패한다. 계층 방향을 지키는 일을 테스트가 아니라 빌드가 맡는다.
- ArchUnit 테스트는 app 모듈에서 모든 모듈의 클래스를 읽어 계속 돈다. 모듈 그래프는 계층만 가르고 영역은 가르지 못하므로, 영역 사이 규칙은 ArchUnit이 맡는다: 다른 영역의 `command` 패키지 import 금지(예: 같은 domain 모듈 안의 `judgment.command.domain`이 `news.command.domain`을 쓰는 것). 계층 규칙은 모듈과 ArchUnit이 함께 검사한다.
- 2단계 engine은 `domain`(필요하면 `application`)만 의존하는 모듈로 붙일 수 있다.
- 빌드 설정이 모듈 수만큼 늘어난다. 공통 설정은 루트 `build.gradle.kts`의 `subprojects {}` 한 곳에 둔다.
- 실행 방법은 그대로 `./gradlew :app:bootRun`이다.

## 변경

- 2026-11-20: `engine` 모듈이 다섯째로 생겼다(ADR-0018). 위 "domain(필요하면 application)만 의존"과 달리 `infra`에 의존한다(JPA 저장소, 토스 시세 어댑터, 마이그레이션을 쓰기 위해서다). engine은 app을 모르고 app도 engine을 모른다. 둘은 DB로만 주고받는다. 의존 방향은 `app`·`engine` → `infra` → `application` → `domain`이다.
