# 0029. application의 유스케이스는 이름 끝에 `UseCase`를 붙인다

## 상태

승인됨 (2026-11-30, 사용자 결정 "usecase에는 Usecase를 써야지 service가아닌"). ADR-0028에서 유스케이스 이름에 관한 부분을 대체한다.

## 맥락

- ADR-0028로 domain의 업무 규칙이 `...Service`가 됐다. application의 유스케이스도 `CollectArticlesService`, `JudgeArticlesService`처럼 `...Service`였다. 같은 접미사가 두 계층에 있어 이름만으로는 계층을 알 수 없었다(ADR-0028 "대가").
- application의 `command/application`에 있는 클래스 가운데 `...Service`는 모두 유스케이스다. 포트를 불러 읽고 쓰는 한 가지 일을 한다.

## 고려한 선택지

- **(가) 그대로 둔다.** 나쁜 점: 계층 구분이 패키지에만 기댄다.
- **(나) 유스케이스는 `UseCase`로 끝낸다.** 좋은 점: 이름만 보고 계층을 안다(`...Service`는 도메인 규칙, `...UseCase`는 유스케이스). 나쁜 점: 이름 24개가 바뀐다.
- **(다) 도메인 서비스 쪽 이름을 다시 바꾼다.** 나쁜 점: 방금 정한 ADR-0028을 되돌린다.

## 결정

**(나)를 고른다.** Kotlin 관례대로 `UseCase`(C 대문자)로 쓴다.

- `command/application`의 `...Service` 24개를 `...UseCase`로 바꿨다. 예: `CollectArticlesUseCase`, `JudgeArticlesUseCase`, `AssessMarketMoodUseCase`, `KillSwitchUseCase`, `WatchlistUseCase`, `BacktestUseCase`.
- 바꾸지 않은 것: 포트 인터페이스, `query`의 조회 구현(`HeatmapService`), infra의 기술 서비스(`TossCredentialService`, `TradingQueryService`). 유스케이스가 아니다. Spring 빈을 만드는 메서드 이름(`collectArticlesService()` 등)은 동작과 상관없어 그대로 두었다.
- 지난 ADR과 계획 문서의 옛 이름은 기록이라 고치지 않는다.

## 확인 방법

- 지켜지는지: `command/application`에 새 유스케이스를 만들면 `...UseCase`로 끝낸다. 리뷰에서 `ddd-reviewer`가 본다.
- 맞았는지: `./gradlew check`가 바꾸기 전과 같은 수의 테스트를 통과한다(domain 380, application 302, infra 308, app 230, engine 28, 2026-11-30).

## 결과

- 좋은 점: 접미사로 계층을 안다. `...Service`는 도메인 규칙, `...UseCase`는 유스케이스, `...Controller`는 웹 입구, `...QueryAdapter`·`...Jpa`는 infra다.
- 대가: 이름이 바뀌어 지난 문서와 이름이 다르다.
