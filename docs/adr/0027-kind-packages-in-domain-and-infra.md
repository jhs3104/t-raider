# 0027. domain과 infra 안을 종류별 패키지로 나눈다

## 상태

승인됨 (2026-11-30, 사용자 결정 "도메인도 vo service 뭐 이렇게 쪼개야지 인프라도 그렇고"). domain의 `service`·`vo` 기준과 이름은 ADR-0028로 대체됐다(2026-11-30).

## 맥락

- 영역마다 `command/domain`과 `infra`가 한 패키지에 평평하게 있었다. domain은 영역마다 파일 4~16개, infra는 5~30개다. 사용자가 IDE에서 찾기 어렵다고 했다(2026-11-30).
- domain 파일 하나에 관련 타입이 여러 개 들어 있었다. 예를 들어 `trading`의 `Inputs.kt`에 20개, `agent`의 `TradeOpinion.kt`에 17개, `ChartDrawing.kt`에 엔티티·enum·리포지터리가 함께 있었다.
- DDD에서 도메인 패키지는 흔히 개념(애그리거트)으로 묶는다. 사용자가 실무에서 쓴 구조는 종류별(entity, vo, service, repository)이다.
- 같은 날 app 모듈의 웹 계층도 `api/controller`, `api/dto`로 나눴다(ADR-0026).

## 고려한 선택지

- **(가) 그대로 둔다.** 좋은 점: 바꿀 것이 없다. 나쁜 점: 찾기 어렵다는 문제가 남는다.
- **(나) 개념별로 나눈다.** 예를 들어 trading을 `rule`, `order`, `safety`로 나눈다. 좋은 점: 함께 바뀌는 것이 함께 있다. 나쁜 점: 경계를 영역마다 새로 정해야 하고, 작은 영역에서는 얻는 것이 적다.
- **(다) 종류별로 나눈다.** domain은 `entity`, `vo`, `service`, `repository`로, infra는 `config`, `scheduler`, `persistence`, `query`, `client`, `file`, `adapter`, `fake`로 나눈다. 좋은 점: 모든 영역이 같은 모양이라 어디에 무엇이 있는지 바로 안다. 사용자가 익숙한 구조다. 나쁜 점: 한 개념의 타입이 여러 패키지로 흩어진다. 예를 들어 주문은 `entity/Order`, `vo/OrderValues`, `repository/Repositories`에 나뉜다.

## 결정

**(다)를 고른다.** (가)는 문제를 남기고, (나)는 경계를 영역마다 정하는 비용에 비해 사용자가 원하는 일관성을 주지 못한다.

### domain

| 패키지 | 기준 |
|---|---|
| `entity` | 리포지터리가 저장하는 것: 저장 메서드(`save`, `insert`, `upsert`, `replace` 등)가 받는 타입. 주문(`Order`), 보유 종목(`Position`), 하루 장부, 거래 기록, 기사, 판정, 채점 결과, 에이전트 메시지 등 |
| `vo` | 값 객체, enum, 결과를 나타내는 sealed 타입, 규칙 설정값(`RuleSet` 등), 입력 스냅샷 |
| `service` | 상태 없는 도메인 규칙(`object`): `RuleEvaluator`, `HitRule`, `SameArticle`, 탐지기, 정책 |
| `repository` | 리포지터리 인터페이스와 저장소에서 읽은 결과 타입(`StoredKillState`, `StoredSameArticle`) |

- 파일 하나에 여러 종류가 섞여 있었으면 종류별로 파일을 나눈다. 대표 타입이 다른 종류로 가면 남은 쪽 파일에 `Values`, `Services`를 붙인다(`ChartDrawingValues.kt`, `BreakoutServices.kt`).
- 파일 안에서만 쓰는 `private` 함수는 그것을 쓰는 타입과 같은 파일에 둔다.
- 고정 값만 가진 `object`(프롬프트 목록 `AgentPrompts`)는 규칙이 아니라 값이므로 `vo`에 둔다.
- `common`(공유 커널)은 나누지 않는다.
- 테스트는 대상 타입과 같은 패키지에 둔다. 여러 패키지를 함께 보는 통합 테스트(DB 계약 뷰, 배선 확인)는 영역의 `infra` 바로 아래에 남긴다.

### infra

| 패키지 | 기준 |
|---|---|
| `config` | `@Configuration` 빈 조립 |
| `scheduler` | 주기 작업 |
| `persistence` | JPA 엔티티, JPA·JDBC 저장소, 계약 뷰 읽기 |
| `query` | 그 영역 `query` 인터페이스를 DB로 구현한 것. 저장소 구현과 한 파일에 있던 조회 구현도 꺼내 둔다(파일 안에서만 쓰던 작은 도우미는 양쪽에 복사). 예외: 한 클래스가 저장과 조회를 같이 구현하면(`JdbcAgentMessageStore`, `ListedStockStore`, `IndexConstituentStore`, `IndicatorObservationStore`) `persistence`에 두고, 외부 API로 조회하는 구현(`TossStockNameLookup`, `TossHeatmapQuoteSource`)은 `client`에 둔다 |
| `client` | 외부 API 어댑터(토스, 한투, FRED, 업비트, DART, EDGAR, 연합, Ollama, Jev) |
| `file` | 동봉 파일·설정 파일 읽기(규칙 파일, 테마 목록, 구성 종목 CSV) |
| `adapter` | 위에 들지 않는 포트 구현(모델 목록, 비상 정지 합치기, 이벤트 발행 등) |
| `fake` | fake 프로필용 가짜 |

- `support`(토스·한투 HTTP 클라이언트 등 기술 공통 코드)는 이미 기술별로 나뉘어 있어 그대로 둔다.

### 바꾸지 않는 것

- 의존 방향, ArchUnit 규칙(`..command.domain..`은 하위 패키지도 포함한다), 편집 훅(`/command/domain/` 아래 경로로 자기 영역을 찾는다)은 그대로 맞다.
- 클래스 이름, 동작, DB 표, JSON 모양은 바꾸지 않는다.

## 확인 방법

- 지켜지는지: `./gradlew check`가 이동 전과 같은 수의 테스트를 통과한다(domain 380, application 302, infra 308, app 230, engine 28, 2026-11-30). 새 파일을 둘 곳은 위 표를 따르고, 리뷰에서 `ddd-reviewer`가 본다.
- 맞았는지: 찾기 쉬워졌는지는 사용자가 판단한다. 한 개념을 고칠 때 여러 패키지를 오가는 일이 잦아 불편하면 (나)로 옮기는 새 ADR을 쓴다.

## 결과

- 좋은 점: 모든 영역이 같은 모양이다. 엔티티, 리포지터리, 외부 API 어댑터를 종류로 바로 찾는다.
- 대가: 한 개념(예: 주문)의 타입이 `entity`, `vo`, `repository`로 흩어진다. 파일 수가 늘었다(domain 78개에서 125개).
- 나중에 볼 것: `entity`의 기준을 "저장되는 것"으로 정해서, 식별자가 있지만 저장되지 않는 타입은 `vo`에 있다. 기준에서 벗어난 채로 둔 것: 저장 메서드가 받는 명령 모양의 묶음(`ClusterAssignment`, `IndexConstituents`)은 `vo`에, 구성 종목 CSV를 읽는 포트 `IndexMembers`는 `repository`에 있다.
