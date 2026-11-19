# 글로벌 지표 직접 그리기 Implementation Plan

> 상태 (2026-11-20): 완료. 글로벌 지표 화면은 구현되어 있다. 히트맵은 이 계획 뒤에 ADR-0015로 다시 넣었다. 체크박스는 갱신하지 않았다.

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 트레이딩뷰 위젯을 걷어 내고, 글로벌 지표 14개를 토스·FRED·업비트에서 직접 받아 빨강 상승·파랑 하락 카드로 그린다.

**Architecture:** market 컨텍스트에 글로벌 지표 도메인·제공자 포트·보드 서비스를 더하고, `MarketQuery.globalIndicators()`로 공개한다. `support.web`에 `GET /api/global-indicators`를 둔다. 화면은 이 API로 직접 카드와 추세선을 그린다.

**Tech Stack:** 기존과 같음 (Kotlin, Spring Boot 4.1.2, RestClient, MockWebServer / React, TypeScript, Vitest).

**Spec:** `docs/superpowers/specs/2026-11-07-t-raid-design.md` (2절, 5절 표, 8절 표의 "글로벌 지표 화면", 11절 "글로벌 지표"), `docs/reference/external-apis.md` (토스, FRED, FRED 추가 시리즈, 업비트).

## Global Constraints

- CLAUDE.md의 모든 규칙(DDD 경계, query 패키지는 View 타입만, 토스는 GET과 토큰만, 키는 환경변수, 테스트는 실제 외부 호출 금지, BigDecimal은 compareTo).
- 색: 빨강 상승 `#f2606b`, 파랑 하락 `#5b8dff`, 보합은 흐린 회색. 숫자 앞에 부호(+/−)를 항상 붙인다.
- 대신 쓴 ETF와 일별 값은 카드에 사실대로 적는다.
- 지표 순서와 묶음은 아래 Task 1의 `GlobalIndicatorId` 순서를 따른다.

## Review Focus

1. 미국장이 닫힌 한국 낮 시간에도 ETF 카드의 등락이 0이 되지 않아야 한다(가격이 속한 날짜 기준 전일 종가 — `TossIndexProvider`가 이미 쓰는 규칙). → Task 1 `etfChangeUsesCloseBeforePriceDate`.
2. 한 출처(FRED 키 없음, 업비트 장애)가 실패해도 나머지 카드는 나와야 한다. → Task 1 `failedProviderDoesNotBreakBoard`.
3. 키가 없으면 "출처 미설정"으로 보여야 한다(업비트는 키가 필요 없어 기본으로 켜져 있다). → Task 1 `unconfiguredWhenKeysBlank`.
4. 추세선이 1개 이하이거나 값이 모두 같아도 화면이 깨지지 않아야 한다. → Task 2 `sparklineHandlesFlatAndShortSeries`.
5. 외부 API가 숫자를 문자열(토스·FRED)과 숫자(업비트)로 다르게 준다. → Task 1 파서 테스트.

---

### Task 1: 글로벌 지표 백엔드

**Files:**
- Create: `app/src/main/kotlin/com/traid/market/command/domain/GlobalIndicator.kt` (`GlobalIndicatorId`, `IndicatorGroup`, `Granularity`, `SeriesPoint`, `GlobalIndicatorSnapshot`)
- Create: `app/src/main/kotlin/com/traid/market/command/application/GlobalIndicatorProvider.kt`, `GlobalIndicatorBoardService.kt`
- Create: `app/src/main/kotlin/com/traid/market/infra/TossIndicatorProvider.kt`, `FredIndicatorProvider.kt`, `UpbitIndicatorProvider.kt`, `fake/FakeGlobalIndicators.kt`
- Create or modify: 전일 종가 선택 규칙을 `TossIndexProvider`와 함께 쓰도록 `market.infra`의 작은 공용 함수로 뽑는다(동작은 그대로).
- Modify: `app/src/main/kotlin/com/traid/market/query/MarketQuery.kt`(+ 구현), `support/config/TraidProperties.kt`(`upbit(baseUrl, enabled=true)`), `application.yml`, 테스트용 `@BlankExternalKeys`(업비트 끔)
- Create: `app/src/main/kotlin/com/traid/support/web/GlobalIndicatorController.kt`
- Test: 각 클래스 테스트, fixtures `fixtures/upbit/*.json`, `fixtures/fred/*`, `fixtures/toss/*`

**Interfaces:**
- Produces (domain, 순서가 화면 순서):
  `enum class IndicatorGroup(val label: String) { US_RISK("미국 위험 신호"), RATES_FX("금리 · 환율"), KR_INDEX("국내 지수"), COMMODITY_CRYPTO("원자재 · 코인") }`
  `enum class GlobalIndicatorId(val label: String, val group: IndicatorGroup, val unit: String, val note: String?)`:
  `NASDAQ100("나스닥100", US_RISK, "$", "QQQ ETF로 대신")`, `SEMICONDUCTOR("반도체", US_RISK, "$", "SOX 지수 대신 SOXX ETF")`, `VIX("VIX 변동성", US_RISK, "pt", "FRED 일별 종가")`, `US_10Y("미 10년물 금리", RATES_FX, "%", "FRED 일별")`, `US_2Y("미 2년물 금리", RATES_FX, "%", "FRED 일별")`, `KR_BOND_3Y("한국 국채 3년", RATES_FX, "%", "일별")`, `KR_BOND_10Y("한국 국채 10년", RATES_FX, "%", "일별")`, `DOLLAR("달러", RATES_FX, "$", "달러 인덱스 대신 UUP ETF")`, `USD_KRW("원/달러 환율", RATES_FX, "원", "토스 참고 환율")`, `KOSPI("코스피", KR_INDEX, "pt", null)`, `KOSDAQ("코스닥", KR_INDEX, "pt", null)`, `GOLD("금", COMMODITY_CRYPTO, "$", "GLD ETF로 대신")`, `OIL("WTI 유가", COMMODITY_CRYPTO, "$", "USO ETF로 대신")`, `BITCOIN("비트코인", COMMODITY_CRYPTO, "원", "업비트 원화")`, `ETHEREUM("이더리움", COMMODITY_CRYPTO, "원", "업비트 원화")`.
  `enum class Granularity { INTRADAY, DAILY }`, `data class SeriesPoint(val time: Instant, val value: BigDecimal)`,
  `data class GlobalIndicatorSnapshot(val id: GlobalIndicatorId, val value: BigDecimal?, val change: BigDecimal?, val changeRate: BigDecimal?, val asOf: Instant?, val granularity: Granularity, val series: List<SeriesPoint> /* 오래된 것부터 */, val source: String, val configured: Boolean)`. 금리(`%` 단위)의 change는 %p 차이, changeRate는 null.
- Produces (application): `interface GlobalIndicatorProvider { fun supports(id: GlobalIndicatorId): Boolean; fun snapshot(id: GlobalIndicatorId): GlobalIndicatorSnapshot }`, `class GlobalIndicatorBoardService(providers, clock) { fun board(): List<GlobalIndicatorSnapshot> }` — 60초 캐시, 제공자 예외는 그 지표만 `value=null, configured=true`로(경고 로그, 예외 클래스만), 담당 제공자가 없으면 `configured=false, source="출처 미설정"`.
- Produces (query, R1): `MarketQuery.globalIndicators(): List<GlobalIndicatorView>`, `data class GlobalIndicatorView(val id: String, val label: String, val group: String, val groupLabel: String, val unit: String, val note: String?, val value: BigDecimal?, val change: BigDecimal?, val changeRate: BigDecimal?, val asOf: Instant?, val granularity: String, val series: List<SeriesPointView>, val source: String, val configured: Boolean)`, `data class SeriesPointView(val time: Instant, val value: BigDecimal)`.
- Produces (API): `GET /api/global-indicators` → `{asOf, groups: [{id, label, indicators: [{id, label, unit, note, value, change, changeRate, asOf, granularity, series: [{time, value}], source, configured}]}]}` — 그룹·지표 순서는 enum 순서.
- 출처별 규칙:
  - 토스 ETF(QQQ, SOXX, UUP, GLD, USO): 현재가 `/api/v1/prices`(한 번에 묶어서), 등락은 가격이 속한 날짜(뉴욕 기준) 이전의 마지막 1d 종가 대비, 추세선은 1m 캔들 최근 120개(INTRADAY). source `"토스증권"`.
  - 토스 코스피·코스닥: `/api/v1/market-indicators/prices` + 1d 캔들로 전일 종가(서울 기준) + 1m 캔들 120개(INTRADAY).
  - 토스 한국 국채 3·10년(`KR_BOND_3Y`, `KR_BOND_10Y`): 현재가 + 1d 캔들 30개(DAILY), change = 현재 − 직전 거래일 종가(%p).
  - 토스 원/달러: `/api/v1/exchange-rate?baseCurrency=USD&quoteCurrency=KRW`의 `midRate`가 값. 24시간 전 값은 같은 엔드포인트의 `dateTime` 파라미터로 받아 change·changeRate를 계산하고, 추세선은 최근 24시간 4시간 간격 7점(INTRADAY). 이 지표는 10분 캐시.
  - FRED(`VIXCLS`, `DGS10`, `DGS2`): 최근 관측 40개 요청, `"."` 제외 후 최근 30개를 추세선(DAILY), 값=최신, change=직전 관측 대비. asOf=관측일 16:00 America/New_York. source `"FRED (일별)"`. 키는 쿼리에 있으니 예외 메시지에 넣지 않는다(기존 FRED 어댑터와 같은 방식).
  - 업비트(`KRW-BTC`, `KRW-ETH`): ticker 한 번에 묶어서, 값=`trade_price`, change=`signed_change_price`, changeRate=`signed_change_rate`, 추세선=10분봉 144개(INTRADAY, 24시간). source `"업비트"`.
  - 토스가 꺼져 있으면(키 없음) 토스 지표는 `configured=false`. FRED 키가 없으면 FRED 지표도 마찬가지. 업비트는 `traid.upbit.enabled`(기본 true), 테스트에서는 끈다.
  - `fake` 프로필: 시안 숫자와 결정적인 추세선을 내는 `FakeGlobalIndicators`.

- [ ] **Step 1: 테스트 작성** — `boardOrdersByEnumAndGroups`, `failedProviderDoesNotBreakBoard`, `unconfiguredWhenKeysBlank`, `cachesFor60Seconds`, `etfChangeUsesCloseBeforePriceDate` (토요일 KST 조회 → 금요일 종가 vs 목요일 종가), `etfPricesFetchedInOneCall`, `krBondChangeIsPercentPoint`, `usdKrwChangeAgainst24HoursAgo`, `fredSkipsDotsAndKeepsThirty`, `fredErrorsHideApiKey`, `upbitParsesNumbersAndSeries`, `upbitDisabledMakesNoRequest`, `globalIndicatorsEndpointShape` (`@WebMvcTest`).
- [ ] **Step 2: 실행 → 실패 확인** — `./gradlew :app:test --tests 'com.traid.market.*' --tests '*GlobalIndicatorController*'`
- [ ] **Step 3: 구현**
- [ ] **Step 4: 실행 → 통과, `./gradlew check`**
- [ ] **Step 5: Commit** — `git commit -m "Serve global indicators from Toss, FRED and Upbit"`

### Task 2: 글로벌 지표 화면

**Files:**
- Modify: `web/src/pages/GlobalIndicators.tsx` (트레이딩뷰 위젯과 S&P500 히트맵 제거, 직접 그린 카드로 교체)
- Create: `web/src/components/IndicatorCard.tsx`, `web/src/components/Sparkline.tsx`, `web/src/lib/sparkline.ts` + `web/src/lib/sparkline.test.ts`
- Modify: `web/src/api/types.ts`, `web/src/api/client.ts`(필요 시), `web/src/api/sample.ts`(예시 데이터)
- Delete: `web/src/components/TradingViewWidget.tsx` (다른 곳에서 안 쓰면)
- Modify: `docs/superpowers/plans/screenshots/` (글로벌 지표 화면 스크린샷 교체), `docs/superpowers/plans/2026-11-07-phase1-design-review.md` (점검 결과 한 절 추가)

**Interfaces:**
- Consumes: Task 1의 `GET /api/global-indicators` JSON.
- Produces: `sparklinePath(points: number[], width: number, height: number): string` — SVG path. 점이 0개면 `""`, 1개면 가운데 수평선, 값이 모두 같으면 가운데 수평선. `formatIndicatorValue(value: number | null, unit: string): string` — `%`는 소수 3자리(예 `4.868%`), `원`은 천 단위 구분 정수(환율은 소수 2자리: 단위 `원`이고 값이 10,000 미만이면 2자리), `pt`·`$`는 소수 2자리, null은 `"—"`. `formatIndicatorChange(change, changeRate, unit)` — 금리는 `+0.025%p`, 그 외는 `+380.50 +4.22%`.

- [ ] **Step 1: 테스트 작성** — `sparkline.test.ts`: `sparklineHandlesFlatAndShortSeries`(0개, 1개, 모두 같은 값), 정상 경로가 `M`으로 시작하고 점 수만큼 좌표를 가짐; `formatIndicatorValue`/`formatIndicatorChange` 단위별 케이스.
- [ ] **Step 2: `npx vitest run src/lib/sparkline.test.ts` → 실패 확인**
- [ ] **Step 3: 구현** — 시안(`docs/superpowers/specs/assets/2026-11-07-global-indicators-mockup.html`)처럼 묶음별 카드 격자. 카드: 이름, 갱신 시각, 현재값, 등락(부호와 색), 추세선(등락 방향 색: 상승 빨강, 하락 파랑, 보합 회색), 하단 작은 글씨로 출처·"장중"/"일별"·대신 쓴 ETF 메모. `configured=false`면 "출처 미설정", `value=null`이면 "데이터 없음". 트레이딩뷰 관련 안내 문구를 모두 지운다. 페이지 상단에 마지막 갱신 시각, 60초마다 갱신. API가 꺼져 있으면 예시 데이터와 "예시 데이터" 표시(기존 규칙).
- [ ] **Step 4: `npm run check` 통과**
- [ ] **Step 5: impeccable `audit` → 수정 → `polish`** (이 화면만). fake 백엔드와 dev 서버를 띄워 1440×900, 1024×768 스크린샷을 찍어 시안과 비교하고, 끝나면 띄운 서버를 모두 끈다.
- [ ] **Step 6: Commit** — `git commit -m "Draw the global indicator cards in the app colors"`
