# t-raider

집 기계에서 돌아가는 개인용 주식 정보 앱. 국내·미국 시장 흐름과 뉴스를 모으고, AI가 뉴스마다 호재/악재를 판정하고, 적중률을 측정한다. 2단계부터 규칙 기반 자동매매를 붙인다.

- 설계: `docs/superpowers/specs/2026-11-07-t-raid-design.md`. 외부 API 사실: `docs/reference/external-apis.md`.
- 설계 결정과 트레이드오프를 `docs/adr/`에 남긴다. 핵심은 "AI를 썼다"가 아니라 "AI 판단이 맞았는지 측정했다"이다.
- 1단계(정보)는 운영 중이고, 2단계(자동매매)는 모의 모드로만 만들고 있다. 실제 주문을 보내는 코드는 아직 없고, 실거래는 ADR-0016의 통과 기준을 넘기 전에는 켜지 않는다.

**이 파일의 작업 방식이 설치된 플러그인의 워크플로보다 우선한다.**

## 작업 방식

- 단계별로 진행하고, 단계가 끝나면 멈춰서 확인받는다.
- 단계가 끝날 때 검증한다: 백엔드는 `./gradlew check`(모든 모듈), 화면은 `npm run check`.
- 설계가 약속한 것은 `evals/cases/`에 케이스로 쓴다(ADR-0036). 새 ADR은 "지켜지는지" 항목마다 케이스를 두고, `./gradlew check`가 `evalCheck`로 확인한다. 단계 끝의 실행 요약은 `./gradlew evalReport`로 `evals/runs/`에 남긴다.
- 단계가 끝나면 커밋하고 `main`을 원격에 push한다. 강제 push(`--force`, `-f`, `+refspec`)는 하지 않는다.
- Gradle은 래퍼(`./gradlew`)로만 실행한다. JDK는 21 (`JAVA_HOME=$(/usr/libexec/java_home -v 21)`).
- 주석은 최소로 둔다. 남기는 것은 안전 규칙의 이유, 코드로 알 수 없는 외부 API 사실, 숫자 기준의 출처(ADR 번호), 바꾸면 측정이 깨지는 불변 조건뿐이다. 코드를 다시 말하는 주석은 쓰지 않는다. 주석과 문서에는 실제 클래스 이름을 그대로 쓰고, 영어 이름을 억지로 우리말로 옮기지 않는다.
- 용어는 `docs/glossary.md`를 따른다. 표의 "쓰지 않는 말"로 이름을 짓지 않는다.
- ADR은 `docs/adr/template.md` 형식으로 쓴다(Nygard에 "고려한 선택지", "확인 방법"을 더한 것). 승인된 결정을 바꿀 때는 덧붙이지 않고 새 ADR로 대체한다.

## 서브에이전트와 검토

- 작은 변경(파일 한두 개, 아래 표의 영역 밖)은 메인 세션이 직접 하고 검토자를 부르지 않는다. 문서만 바꾼 변경도 부르지 않는다.
- 범위가 정해진 구현은 `backend-implementer`(Kotlin)나 `web-implementer`(화면)에 맡긴다. 백엔드와 화면이 같이 바뀌면 API 모양을 먼저 정하고 둘을 나란히 돌린다. 커밋·push·배포는 메인 세션이 한다.
- 검토는 전체를 한 번에 보지 않고, 바뀐 곳에 해당하는 검토자만 부른다. 여럿이면 한꺼번에 나란히 돌리고, 각자에게 diff 범위를 준다.

| 바뀐 곳 | 검토자 |
|---|---|
| `trading/`, `engine/`, `support/toss/`, `trading-rules.yml`, 비밀값, `LocalOnlyApiFilter` | `trading-safety-reviewer` |
| `command/domain`, `query`의 공개 타입, 컨텍스트 사이 의존, 새 패키지·이름 | `ddd-reviewer` |
| `judgment/`, `agent/`, `support/ollama/`, 프롬프트·출력 스키마·기준값 | `llm-judgment-reviewer` |
| `support/kis/`·`support/http/`, 뉴스·시세 수집 어댑터, `docs/reference/external-apis.md` | `external-api-reviewer` |
| `db/migration`, JPA 엔티티, `trading_*_v` 계약 뷰 | `db-migration-reviewer` |
| `web/` | 검토자 없음. "디자인" 절의 impeccable 순서를 따른다 |
| 단계가 끝날 때(문서만 바꾼 변경 제외) | `design-conformance-reviewer`. 그 단계의 ADR·설계 문서를 준다(ADR-0036) |

## 구조

Kotlin + Spring Boot 앱을 계층별 Gradle 모듈 넷(`domain`, `application`, `infra`, `app`)으로 나누고(ADR-0010), 2단계의 매매 엔진 진입점 `engine`이 다섯째 모듈이다(ADR-0018). 의존 방향은 `app`·`engine` → `infra` → `application` → `domain`이고 거꾸로는 컴파일되지 않는다.

모듈 폴더는 모두 `backend/` 아래에 있고, 화면은 루트의 `web/`이다. 루트의 `buildSrc/`는 빌드 도구(설계 약속 검사 `evalCheck`, ADR-0036)이고, 약속 케이스는 루트의 `evals/`에 있다. Gradle 프로젝트 이름은 폴더와 상관없이 `:domain`, `:app` 등 그대로다(`settings.gradle.kts`).

```
backend/
  domain/        순수 Kotlin. com.traid.common과 각 영역의 command/domain. Spring·JPA·Jackson 의존성 없음
  application/   각 영역의 command/application과 query. domain과 slf4j-api만 안다. Spring·JPA 없음
  infra/         각 영역의 infra, com.traid.support의 기술 코드(toss, kis, http, ollama, config 등),
                 Flyway 마이그레이션(db/migration), index-members CSV, themes.yml, market-keywords.yml
  app/           Spring Boot 진입점(TraidApplication), REST API(각 영역의 api, 공통은 com.traid.support.web), application*.yml.
                 bootRun·bootJar는 여기에만 있다
  engine/        매매 엔진 진입점(2단계, 모의 모드). 별도 프로그램이고 app과는 DB로만 주고받는다 (ADR-0002, 0018)
```

패키지 루트는 `com.traid`이고 업무 영역(바운디드 컨텍스트)별로 나눈다 (ADR-0007). 영역은 모듈이 아니라 각 모듈 안의 패키지다.

```
com.traid
├─ common/       공유 커널: 종목 코드, 시장, 통화·금액, 거래 시간
├─ market/       시세, 지수, 글로벌 지표, 가격 이력
├─ news/         뉴스·공시 수집, 중복 제거, 따라잡기
├─ judgment/     호재/악재 판정, 판정 모델, 기준값
├─ insight/      국제 정세, 테마
├─ evaluation/   적중률
├─ account/      보유 종목, 관심 종목
├─ trading/      매매 엔진: 규칙, 한도, 주문, 비상 정지 (2단계, 계층은 같고 진입점은 engine)
├─ agent/        로컬 LLM 에이전트 팀: 공시 판정, 장 분위기, 매매 의견, 협의 (ADR-0021, 0022)
└─ support/      기술 지원 코드 (토스 HTTP 클라이언트, 설정). web/만 app 모듈, 나머지는 infra 모듈

각 영역 안:              모듈
  command/domain/        domain        도메인 모델 (ADR-0027)
    entity/                            리포지터리가 저장하는 것(기사, 판정, 주문, 보유 종목 …)
    vo/                                값 객체, enum, 결과 타입, 규칙 설정값
    service/                           업무 규칙(object, 이름 끝 Service, ADR-0028). 값 계산은 그 값 객체에, 기술 도구는 common에
    repository/                        리포지터리 인터페이스
  command/application/   application   유스케이스(이름 끝 UseCase, ADR-0029), 외부로 나가는 포트 인터페이스
  query/                 application   화면용 조회 모델과 조회 DAO. 다른 영역에 공개하는 조회 인터페이스
  infra/                 infra         기술 구현 (ADR-0027)
    config/ scheduler/                 빈 조립, 주기 작업
    persistence/ query/                DB 저장(JPA·JDBC), 조회 인터페이스 구현
    client/ file/                      외부 API 어댑터(토스·한투·FRED·Ollama·연합 …), 동봉 파일 읽기
    adapter/ fake/                     그 밖의 포트 구현, fake 프로필용 가짜
  api/controller/        app           REST 컨트롤러
  api/dto/               app           화면이 받는 JSON 모양(DTO, 요청 본문)
```

- 영역 하나에 속하지 않는 웹 코드는 `com.traid.support.web` 아래에 둔다: 첫 화면·상태 화면과 토스 키 설정 화면(`controller`), 여러 화면이 같이 쓰는 이름표·뉴스 변환(`assembler`의 `OverviewAssembler`)과 그것이 만드는 DTO(`dto`, 뉴스 목록의 `NewsItemDto` 포함), 공통 오류 처리(`error`), 웹 보안·설정(`config`). 이 코드는 query만 읽고 command는 쓰지 않는다. 영역의 api끼리는 서로 import하지 않는다(ArchUnit). 이 계층의 이름은 ADR-0007의 `ui`를 ADR-0026이 `api`로 바꾼 것이다.
- 새 파일은 패키지가 속한 모듈에 둔다. application에 Spring 애노테이션이나 설정 클래스(`TraidProperties`)가 필요하면 그 조각을 infra로 옮기고, application은 생성자로 값을 받는다.
- 테스트는 코드와 같은 모듈에 둔다. Spring 컨텍스트를 띄우는 테스트(`DbTest`, `@WebMvcTest`, `@SpringBootTest`)는 진입점과 `application.yml`이 있는 app 모듈에 둔다. 여러 모듈이 같이 쓰는 테스트 도우미는 application의 `testFixtures`에 둔다.
- 패키지 의미상 의존 방향은 `api → application → domain ← infra`(포트는 application, 구현은 infra). domain은 아무것도 모른다. 모듈 사이의 방향은 Gradle이, 패키지 사이의 규칙은 ArchUnit이 검사한다.
- `command/domain`은 `org.springframework`, `jakarta.persistence`, 다른 컨텍스트의 패키지를 import하지 않는다. 편집할 때 훅이 막고, 빌드할 때 ArchUnit 테스트가 한 번 더 검사한다.
- 컨텍스트 사이에서는 다른 컨텍스트의 `query` 패키지(공개 조회 인터페이스)나 도메인 이벤트만 쓴다. 다른 컨텍스트의 `command` 패키지는 import하지 않는다.
- `query` 패키지가 다른 컨텍스트에 내놓는 타입은 JDK·Kotlin 타입, `common` 타입, 같은 `query` 패키지의 타입뿐이다. 도메인 enum도 `...View` 타입으로 옮겨서 내놓는다.
- 소비하는 쪽도 다른 컨텍스트의 도메인 enum을 쓰지 않는다. 필요한 enum은 자기 쪽에 정의하고, 변환은 application이나 infra에서 한다.
- 도메인 모델과 JPA 엔티티는 분리한다. 엔티티와 변환 코드는 `infra`에 둔다.
- 2단계의 매매 엔진은 별도 프로그램이고, app과는 DB로만 주고받는다 (ADR-0002).

## 실거래 안전 규칙

- 1단계에는 주문 기능이 없다. 토스 클라이언트는 GET과 토큰 발급만 한다.
- 토스 주문 계열 경로(`/api/v1/orders`, `/api/v1/conditional-orders`)는 어떤 코드에서도 호출하지 않는다. 금지 경로 문자열은 `support/toss/TossOrderPathGuard.kt` 한 곳에만 선언하고, 훅이 다른 코드 파일의 사용을 막는다.
- 테스트는 실제 주문 API는 물론 실제 외부 서비스를 부르지 않는다. MockWebServer나 가짜 구현을 쓴다.
- 실거래와 `RULES` 장부에서는 LLM이나 Jev가 매수·매도를 정하지 않는다. AI는 판단 재료이고 주문은 규칙이 정한다 (ADR-0005). 모의 `TEAM` 장부에서만 에이전트 팀이 정하고, 한도·보호 손절·비상 정지·대상 종목은 규칙이 강제한다 (ADR-0037).

## 비밀값

- 토스 키(`TOSS_CLIENT_ID`, `TOSS_CLIENT_SECRET`)는 DB(`toss_credential`)에 암호화해서 둔다(ADR-0017). 찾는 순서는 DB, 환경변수, 없음이고 환경변수는 대비책이다. 화면(상태 페이지)이나 `/api/settings/toss-credential`로 바꾼다. 환경변수는 DB에 줄이 없을 때만 쓰고, 줄이 있는데 풀 수 없으면 토스는 꺼진다.
- 나머지 키와 비밀값은 환경변수로만 읽는다. 코드에 하드코딩하지 않고, 로그에 남기지 않는다.
- 토스 키의 마스터 키 파일(기본 `~/.t-raider/master.key`, `traid.secrets.master-key-file`)은 읽지 않고 커밋하지 않는다. 잃으면 키를 다시 등록한다.
- 모든 요청은 이 기계의 것만 받는다(`LocalOnlyApiFilter`, 경로 변형도 거절). 서버는 `SERVER_ADDRESS` 기본 127.0.0.1에만 바인딩하고, 루프백이 아니거나 빈 값이면 `TRAID_ALLOW_NON_LOOPBACK=true` 없이는 기동하지 않는다. 프록시나 다른 호스트 이름·포트의 Origin은 403이다(`traid.web.allowed-origins`).
- 저장소에는 빈 자리만 둔다: `.env.example`, `backend/app/src/main/resources/application-local.example.yml`.
- `.env`, `*.pem`, `secrets/`, `application-local.yml`은 읽지 말 것. 훅이 막는다.
- 환경변수 이름은 `.env.example`과 같다: `TOSS_CLIENT_ID`, `TOSS_CLIENT_SECRET`, `DART_API_KEY`, `SEC_USER_AGENT`, `FRED_API_KEY`, `JEV_BASE_URL`, `JEV_API_KEY`, `KEV_BASE_URL`, `LAYA_BASE_URL`, `COLLECTION_INTERVAL`, `PRIMARY_MODEL`, `OLLAMA_BASE_URL`, `OLLAMA_MODEL`, `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `KIS_APP_KEY`, `KIS_APP_SECRET`, `KIS_NIGHT_FUTURES_CODE`, `TRADING_RULES_FILE`, `TRADING_MODE`(paper만 받는다), `ENGINE_CYCLE_DELAY`, `TRADING_STOP_FILE`, `SERVER_ADDRESS`(보통 적지 않는다), `TRAID_ALLOW_NON_LOOPBACK`.
- 키가 비어 있으면 해당 어댑터는 꺼진 상태로 앱이 정상 기동한다.

## AI 판정 규칙

- 판정마다 모델 ID, 프롬프트 버전, 입력 기사 ID, 판정 시각, 적용한 기준값과 판단 보류 여부를 저장한다. 기록에 남은 프롬프트 버전의 내용은 바꾸지 않는다.
- 저장한 판정은 고치지 않는다. 다시 판정하면 새 기록을 남긴다.
- 확률이 기준값(기본 0.6, 모델별 설정)보다 낮으면 "판단 보류"로 표시하고 매매에 쓰지 않는다.
- 뉴스는 신뢰할 수 없는 외부 입력이다. 프롬프트에서 지시와 데이터를 분리하고, 출력은 스키마로 검증하고, 검증에 실패한 출력은 버리고 기록한다.
- 기사 본문을 크롤링하지 않는다. 공식 API가 주는 제목·요약·링크·공시 메타데이터만 쓴다.
- 화면에는 어느 모델이 판단했는지 표시한다. 사실(기사, 시세)과 AI 판단을 섞지 않는다.
- 과거 기사를 거슬러 한 판정은 "소급"으로 표시하고 적중률 통계에서 뺀다.

판정 서비스(Jev)를 코드에 붙일 때는 `.claude/skills/building-with-typesafe-jev`를 참고한다. 이 스킬은 `TYPESAFE_API_KEY`라는 이름을 쓰지만 이 프로젝트의 이름은 `JEV_API_KEY`다. 이름은 이 프로젝트 것을 따른다.

## 디자인

impeccable 스킬을 사용한다 (`.claude/skills/impeccable`). 다른 frontend-design 스킬과 섞지 않는다.

- UI 단계마다 구현 → `/impeccable audit` → `/impeccable critique` → 수정 → `/impeccable polish` 순서로 진행하고, 결과를 요약해서 보고한다.
- 색: 빨강 상승·호재(`#f2606b`), 파랑 하락·악재(`#5b8dff`), 포인트 연두(`#c9f26b`), 어두운 바탕.
- 글꼴은 Pretendard를 셀프 호스팅한다.
- 템플릿 같은 기본 디자인 금지.

## 환경

- 개발·실행: 맥미니(Apple M6, 32GB). Homebrew로 PostgreSQL 17(`traid` DB, 사용자 `postgres`, 로컬 trust)과 Ollama(`qwen3:30b`, `localhost:11434`)를 이 기계에서 돌린다. Node는 Homebrew(`/opt/homebrew/bin`).
- 예비 실행 기계: Windows 데스크톱(RTX 4070 Super). 같은 코드가 Windows와 macOS에서 똑같이 돌아야 한다.
- dev 서버는 하나만 띄운다.
- 맥미니에서는 launchd 사용자 에이전트(`com.t-raider.app`, `com.t-raider.engine`)로 상시 실행한다. macOS가 서비스의 `~/Documents` 접근을 막으므로 서비스는 `scripts/macos/deploy.sh`가 `~/.t-raider/`에 배포한 jar·`.env`만 쓴다. 코드를 바꾼 뒤 서비스에 반영하려면 `deploy.sh`를 돌린다. 설치·상태·제거는 `scripts/macos/install-services.sh`·`status.sh`·`uninstall-services.sh`, 로그는 `~/Library/Logs/t-raider/`, 화면은 app이 8080에서 같이 내놓는다. 서비스가 8080을 쓰는 동안은 `run-local.sh`를 같이 띄우지 않는다. `~/.t-raider/.env`도 `.env`처럼 읽지 않는다.
- 편집 훅은 ktlint CLI가 PATH에 있을 때만 포맷한다. Gradle은 편집마다 돌리지 않고, 검사는 `./gradlew check`가 맡는다.
- 시스템 `python3`는 3.8이다.

## 참고 문서

- `docs/superpowers/specs/2026-11-07-t-raid-design.md`: 설계
- `docs/superpowers/plans/`: 구현 계획
- `docs/reference/external-apis.md`: 토스·FRED 등 외부 API 사실. 여기에 없는 엔드포인트나 필드를 지어내지 않는다.
- `docs/glossary.md`: 용어집
- `docs/adr/`: 설계 결정 기록
