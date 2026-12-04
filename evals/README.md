# evals

설계(ADR, 설계 문서)가 약속한 것을 케이스로 모으고 확인한다(ADR-0036).

```
cases/<adr>/*.yml   약속 하나가 파일 하나. 폴더 이름은 adr-0035처럼 쓴다
rubrics/            design 케이스의 채점 기준
runs/               실행 요약(<날짜>-report.md)
```

## 케이스

```yaml
id: ADR-0035#news-exits-off          # ADR-0000#소문자-이름, 저장소에서 하나뿐
claim: 두 뉴스 청산은 파일이 null이라고 적을 때 꺼지고, 키가 없으면 코드 기본값(악재 판정 청산 0.8, sell 의견 청산 꺼짐)을 따른다(null·기본값 로더 테스트)
source: docs/adr/0035-chart-engine-news-only-blocks.md   # 있는 파일
kind: test                            # test | static | design
check:
  - TradingRulesLoaderTest.theNegativeJudgmentExitIsOffOnlyWhenTheFileSaysNull
  - TradingRulesOpinionLoaderTest.theSellOpinionExitIsOffUnlessTheFileTurnsItOn
```

`evals/cases/adr-0035/news-exits-off.yml` 그대로다. 그 밖의 필드는 둘이다.

- `note`: 사정을 적는다. 기계는 읽지 않는다.
- `pending`: design 케이스에만 쓴다. 아직 만들지 않은 단계(예: `ADR-0035 3단계`)를 적는다.

`source`는 약속이 적힌 문서다. ADR 본문이 아니라 설계 문서(`docs/superpowers/specs/`)나 `CLAUDE.md`에 적힌 약속이면 그 파일을 쓴다. `docs/adr/` 아래 파일이면 id의 번호와 같아야 한다.

| kind | `check` | 기계가 보는 것 |
|---|---|---|
| `test` | `클래스.메서드` 목록. 백틱 이름은 공백까지 그대로 쓴다 | `backend/*/src/test/kotlin`(또는 `buildSrc/src/test/kotlin`)에 `클래스.kt`가 있고 그 안에 `fun 메서드(`가 있다. 통과는 `./gradlew check`의 테스트가 보장한다 |
| `static` | `{ type: ... }` 목록 | 아래 세 검사기 |
| `design` | `evals/rubrics/` 아래 채점 기준 파일 | 파일이 있는지만. 통과·실패는 `design-conformance-reviewer`가 낸다 |

모르는 필드가 있으면 실패한다.

`static` 검사기:

- `rules`: `path`(출고 규칙 `backend/infra/src/main/resources/trading-rules.yml`의 점 경로)와 `equals`(값, 목록, `null`). 키가 없으면 실패한다. `null`과 "없음"은 다르다.
- `forbidden`: `glob`에 맞는 파일 어디에도 `text`가 없다. `except`(glob 목록)는 뺀다. glob에 맞는 파일이 없으면 실패한다(검사가 헛돌지 않게).
- `exists`: `path`의 파일이나 폴더가 있다.

glob은 저장소 루트에서 `/`로 쓴다. `**`는 폴더를 건너고, `*`·`?`는 한 폴더 안이다. Gradle 산출물(`build.gradle.kts`·`settings.gradle.kts` 옆의 `build`), `.gradle`, `node_modules`, `.git`, `.claude/worktrees` 아래는 보지 않는다.

## 돌리기

```
JAVA_HOME=$(/usr/libexec/java_home -v 21) ./gradlew evalCheck    # ./gradlew check에 들어 있다
JAVA_HOME=$(/usr/libexec/java_home -v 21) ./gradlew evalReport   # runs/<날짜>-report.md를 쓴다. check에는 없다
```

- `evalCheck`는 형식 오류, 없는 테스트, 어긋난 정적 사실을 케이스 id와 이유로 한 번에 모두 보여 주고 빌드를 멈춘다.
- 단계 끝에 `evalReport`를 돌리고, `design-conformance-reviewer`의 design 케이스 결과를 같은 보고서의 "검토자 결과"에 적는다. `pending` 케이스는 보고서의 "남은 단계" 절에 따로 모인다.
- 검사기는 `buildSrc/`에 있고, 그 테스트는 buildSrc를 만들 때마다 돈다.

## 규칙

- 0036부터 새 ADR은 "확인 방법 - 지켜지는지"의 항목마다 케이스를 쓴다. 쓰지 못하는 항목은 ADR에 "(수동)"으로 적는다.
- 아직 만들지 않은 단계의 약속은 `pending`을 단 `design` 케이스로 둔다. 검토자는 채점하지 않고 목록에만 올린다. 그 단계를 만드는 커밋에서 `pending`을 지우고 채점받는다.
- 케이스를 지우거나 약하게 바꾸려면 출처 ADR이 대체됐거나, 같은 커밋에서 이유를 적는다.
