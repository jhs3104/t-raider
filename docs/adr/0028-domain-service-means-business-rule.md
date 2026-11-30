# 0028. 도메인 서비스는 업무 규칙만 두고 이름 끝에 `Service`를 붙인다

## 상태

승인됨 (2026-11-30, 사용자 결정 "상태없는 계산 비즈니스 로직도 아닌데 서비스가 맞나?", "서비스는 Service라고 붙여주는게 좋을거같은데"). ADR-0027의 domain `service`·`vo` 기준을 대체한다. application 유스케이스의 이름은 ADR-0029로 대체됐다(2026-11-30).

## 맥락

- ADR-0027은 "상태 없는 `object`"를 모두 `service`에 두었다. 그래서 업무 규칙(진입 규칙, 한도, 적중 판정)과 값 계산(표본 통계, 외부 키 만들기), 기술 도구(JSON 정규화, HTML 제거), 상수 목록(사유 이름, 계획 값 이름)이 한 패키지에 섞였다.
- 도메인 서비스는 업무 규칙이지만 엔티티나 값 객체 하나에 넣기 어려운 것을 두는 자리다. 상태가 없다는 것은 결과이지 기준이 아니다. 사용자가 이를 지적했다.
- 같은 날 `ThemeMetrics`를 값 객체로 바꿨다(커밋 15a9c65).

## 고려한 선택지

- **(가) ADR-0027 그대로 둔다.** 좋은 점: 바꿀 것이 없다. 나쁜 점: `service`라는 이름이 담긴 것을 설명하지 못한다.
- **(나) 성격대로 나누고, 서비스는 이름으로도 드러낸다.** 업무 규칙만 `service`에 남기고 이름 끝에 `Service`를 붙인다. 값 계산은 그 값 객체의 행동으로, 상수 목록은 `vo`로, 기술 도구는 `common`으로 옮긴다. 좋은 점: 패키지와 이름이 담긴 것을 말한다. 나쁜 점: 이름이 길어지고(`RuleEvaluatorService`), application 유스케이스(`...Service`)와 접미사가 같다.
- **(다) (나)와 같되 이름은 `Policy`, `Rule`, `Detector`처럼 역할로 둔다.** 좋은 점: 이름이 짧고 하는 일을 말한다. 나쁜 점: 사용자가 원한 일관된 접미사가 아니다.

## 결정

**(나)를 고른다.** (가)는 지적된 문제를 남기고, (다)는 사용자가 원한 이름 규칙이 아니다.

| 성격 | 자리 | 예 |
|---|---|---|
| 업무 규칙(엔티티·값 객체 하나에 넣기 어려운 것) | `command/domain/service`, 이름 끝 `Service` | `RuleEvaluatorService`, `LimitCheckService`, `KillSwitchPolicyService`, `HitRuleService`, `SameArticleService`, `TitleNormalizerService` |
| 값에 붙는 계산 | 그 값 객체의 속성·companion 함수 | `ThemeMetrics.growth`, `SampleSummary.of`, `ExternalKey.ofUrl`, `Symbol.normalize` |
| 상수 목록 | `vo` | `PlanKeys`, `Rejection` |
| 업무와 상관없는 기술 도구 | `com.traid.common` | `CanonicalJson`, `HtmlText`, `Returns` |

- 이름이 겹치지 않게 다른 쪽 이름을 바꿨다. application의 `MarketMoodService`는 유스케이스 이름 규칙(동사로 시작)에 맞춰 `AssessMarketMoodService`로, infra의 조회 구현 `GoLiveGateService`는 `GoLiveGateQueryAdapter`로 바꿨다.
- 같은 `...Service`라도 자리로 구분한다. `command/domain/service`는 순수한 업무 규칙(`object`, 저장소·외부 호출 없음)이고, `command/application`은 유스케이스(포트를 부르고 저장한다)다.
- 지난 ADR과 계획 문서에 적힌 옛 이름은 기록이라 고치지 않는다. 용어집의 코드 이름은 새 이름으로 고쳤다.
- 클래스 이름이 DB나 입력 스냅샷에 문자열로 남는 곳은 없다(확인: 예외 이름을 로그에 남기는 곳뿐). 그래서 이름을 바꿔도 저장된 기록의 뜻은 같다.

## 확인 방법

- 지켜지는지: `command/domain/service`의 `object`는 이름이 `Service`로 끝난다. 새 계산이 값 하나에만 기대면 그 값 객체에 둔다. 리뷰에서 `ddd-reviewer`가 본다.
- 맞았는지: `./gradlew check`가 이동 전과 같은 수의 테스트를 통과한다(domain 380, application 302, infra 308, app 230, engine 28, 2026-11-30).

## 결과

- 좋은 점: `service` 패키지와 `...Service` 이름만 보면 업무 규칙이다. 값 계산이 값 옆에 있다.
- 대가: 이름이 길어졌다. domain과 application이 같은 접미사를 써서 패키지를 함께 봐야 계층을 안다.
- 나중에 볼 것: 적중 판정 규칙(`HitRuleService` 등)은 업무 규칙이라 서비스에 두었다. 판정 결과 값 객체의 행동으로 옮길지는 쓰는 곳이 늘 때 다시 본다.
