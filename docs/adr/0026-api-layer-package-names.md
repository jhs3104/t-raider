# 0026. 영역의 웹 입구 계층을 `api`로 부르고 `controller`와 `dto`로 나눈다

## 상태

승인됨 (2026-11-30, 사용자 결정 "ui보다 api가 맞지않아?", "패키지 controller dto 이런식으로"). ADR-0007의 `ui` 계층 이름을 대체한다.

## 맥락

- ADR-0007은 영역마다 `command/domain`, `command/application`, `query`, `infra`, `ui`를 두기로 했다. 그런데 REST 컨트롤러는 영역별 `ui`가 아니라 `com.traid.support.web` 한 패키지에 모여 있었다. 23개 파일(컨트롤러 18개, DTO 묶음 `ApiModels.kt`, 보안 필터·설정)이 한 목록에 섞여 찾기 어려웠다(2026-11-30 사용자 지적).
- 같은 날 컨트롤러를 영역별 `ui` 패키지로 옮겼다(커밋 ab5424f). 그 뒤 이름이 문제로 남았다. app 모듈은 화면을 그리지 않는다. 화면은 `web/`(React)이고, app은 그 화면에 JSON을 내놓는 REST 입구다.
- 사용자가 실무에서 쓴 구조는 `api`(컨트롤러와 유스케이스), `domain`, `infra`였다. 여기서는 유스케이스를 웹 입구와 엔진이 같이 쓰므로 `application`에 따로 둔다. 이 결정은 바꾸지 않는다.

## 고려한 선택지

- **(가) `ui`로 둔다.** ADR-0007의 이름 그대로다. 나쁜 점: 화면이 없는 모듈에 `ui`라는 이름이 붙어, 처음 보는 사람이 화면 코드를 찾게 된다.
- **(나) `api`로 바꾼다.** 하는 일(HTTP API)을 그대로 말한다. 사용자가 실무에서 쓴 이름과도 같다. 나쁜 점: ADR-0007과 이름이 달라져 이 ADR이 하나 는다.
- **(다) 계층 이름 없이 `controller`, `dto`를 영역 바로 아래에 둔다.** 좋은 점: 경로가 짧다. 나쁜 점: `command`, `query`, `infra`와 같은 높이에 기술 종류 이름이 섞인다. `dto`만으로는 `query`의 `...View`나 infra의 외부 API 응답 클래스와 구분되지 않는다. ArchUnit도 계층을 한 이름으로 묶지 못한다.

## 결정

**(나)를 고른다.** (가)는 이름이 하는 일과 맞지 않고, (다)는 계층 이름이 사라져 경계를 이름으로 읽을 수 없다.

- 영역 안 웹 입구는 `com.traid.<영역>.api`이고, 그 안을 `controller`(REST 컨트롤러)와 `dto`(화면이 받는 JSON 모양, 요청 본문)로 나눈다. 컨트롤러 파일 안에 두던 data class도 `dto`로 꺼낸다.
- 영역 하나에 속하지 않는 웹 코드는 `com.traid.support.web` 아래에 둔다. 첫 화면·상태 화면·토스 키 설정은 `controller`, `OverviewAssembler`는 `assembler`, 그것이 만드는 DTO는 `dto`, 공통 오류 처리는 `error`, 보안 필터와 웹 설정은 `config`다.
- 의존 방향은 `api → application → domain ← infra`다. 영역의 api는 자기 영역의 `command.application`과 `query`, 다른 영역의 `query`, `common`, `support.web`만 쓴다.
- domain 모듈은 이 결정의 범위가 아니다. domain을 `entity`, `vo` 같은 종류로 나누는 것은 따로 정한다.

## 확인 방법

- 지켜지는지: ArchUnit(`ArchitectureTest`).
  - `support.web`과 `..api..`는 `command.domain`을 모른다.
  - `support.web`은 어떤 `command`도 쓰지 않는다.
  - 한 영역의 `api`는 다른 영역의 `api`를 쓰지 않는다.
  - 도메인과 application은 `..api..`를 모른다.
- 테스트는 컨트롤러와 같은 패키지에 둔다. 두 영역의 컨트롤러를 한 테스트에서 시험하지 않는다(ArchUnit은 테스트 코드를 보지 않으므로 `ddd-reviewer`가 본다).
- 맞았는지: 화면이 받는 JSON 모양과 URL은 바뀌지 않아야 한다. 컨트롤러 테스트와 배포 뒤 주요 API 응답 코드로 확인했다(2026-11-30).

## 결과

- 좋은 점: 영역을 알면 컨트롤러와 DTO가 어디 있는지 바로 안다. 계층 이름이 하는 일과 맞는다.
- 대가: 패키지 깊이가 한 단계 늘었다(`market.api.controller`). ADR-0007과 이름이 달라 이 ADR을 함께 읽어야 한다.
- 나중에 볼 것: 뉴스 목록 DTO(`NewsItemDto`)는 `OverviewAssembler`가 만들어서 `support.web.dto`에 있다. 뉴스 화면이 첫 화면과 다른 모양을 갖게 되면 `news.api.dto`로 옮긴다.
