# t-raid

집 기계에서 돌아가는 개인용 주식 정보 앱이다. 국내·미국 시장 흐름과 뉴스를 모으고, AI가 뉴스마다 호재/악재를 판정한다. 국제 정세와 테마를 정리하고, 판정이 맞았는지 적중률로 측정한다. 전부 로컬에서 돌고, 2단계부터 규칙 기반 자동매매를 붙인다.

## 구조

Kotlin + Spring Boot 앱 하나를 DDD 방식으로 업무 영역별 패키지(`com.traid.market`, `news`, `judgment`, `insight`, `evaluation`, `account`, 공유 커널 `common`)로 나눈다. 영역 안은 `command/domain`, `command/application`, `query`, `infra`, `ui`로 나뉜다. 자세한 규칙은 `CLAUDE.md`와 `docs/adr/0007-ddd-package-structure.md`에 있다.

- `docs/superpowers/specs/`: 설계
- `docs/superpowers/plans/`: 구현 계획
- `docs/reference/`: 외부 API 정리
- `docs/adr/`: 설계 결정 기록
- `docs/glossary.md`: 용어집
- `.claude/`: Claude Code 작업 환경(훅, 에이전트, 스킬)

## 상태

1단계(정보) 진행 중. 주문 기능은 없다.

## 실행 방법

Task 14에서 채운다.
