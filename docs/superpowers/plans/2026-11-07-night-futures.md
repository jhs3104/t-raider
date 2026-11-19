# 코스피200 야간선물 (한투) Implementation Plan

> 상태 (2026-11-20): 구현됨(한투 웹소켓 어댑터). 실키로 필드·단위를 확인하기 전이다. 체크박스는 갱신하지 않았다.

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 메인 지수판의 "코스피200 야간선물"을 한국투자증권 웹소켓 실시간 체결로 채우고, 글로벌 지표에 EWY(미국 상장 한국 ETF) 카드를 더한다.

**Architecture:** `com.traid.support.kis`에 읽기 전용 한투 클라이언트(접속키 발급, 종목 마스터, 웹소켓 구독)를 둔다. market 컨텍스트의 `IndexQuoteProvider` 구현 `KisNightFuturesProvider`가 마지막 체결을 돌려주고, 마지막 체결은 재시작해도 남도록 DB 한 줄에 저장한다. 기존 `NightFuturesNotConfigured`는 키가 없을 때만 쓴다.

**Tech Stack:** 기존과 같음. 웹소켓은 JDK `java.net.http.WebSocket`(추가 의존 없음).

**Spec:** `docs/superpowers/specs/2026-11-07-t-raid-design.md` 8절 표 "코스피200 야간선물", `docs/reference/external-apis.md` "코스피200 야간선물 (한국투자증권 Open API)".

## Global Constraints

- CLAUDE.md 규칙 전부. 한투도 토스처럼 읽기 전용이다: 허용하는 HTTP 호출은 `POST /oauth2/Approval`과 마스터 파일 GET뿐. `/uapi/` 아래 `/trading/` 경로는 `support/kis/KisOrderPathGuard.kt` 한 곳에만 선언하고 막는다.
- 키 이름: `KIS_APP_KEY`, `KIS_APP_SECRET`(둘 다 있어야 켜짐). 선택: `KIS_NIGHT_FUTURES_CODE`(비우면 마스터에서 최근월 자동 선택). `.env.example`에 추가하고 `@BlankExternalKeys`에서 비운다.
- 키, 접속키(approval_key)를 로그·예외 메시지에 넣지 않는다.
- 테스트는 실제 한투·마스터 서버를 부르지 않는다(MockWebServer, 가짜 웹소켓 서버 또는 메시지 처리 함수 단위 테스트).

## Review Focus

1. 앱이 아침에 재시작돼도 밤새 마지막 야간선물 값이 보여야 한다. → `lastTickSurvivesRestart`.
2. 웹소켓이 끊기면 다시 붙어야 하고, 무한히 빠르게 재시도하면 안 된다. → `reconnectsWithBackoff`.
3. 마스터 파일이 cp949라 깨지지 않게 읽어야 하고, 최근월이 만기되면 다음 날 새 코드로 바뀌어야 한다. → `picksNearestKospi200FuturesFromMaster`, `refreshesCodeDaily`.
4. 부호 처리: 대비 값이 부호 없이 와도 하락이면 음수가 되어야 한다. → `signCodeAppliesToChange`.
5. 장 상태: 18:00~06:00 KST는 "장중", 그 밖은 "마감". → `nightSessionStatus`.

---

### Task 1: 한투 야간선물과 EWY

**Files:**
- Create: `app/src/main/kotlin/com/traid/support/kis/KisOrderPathGuard.kt`, `KisApprovalClient.kt`, `KisFuturesMaster.kt`, `KisNightFuturesStream.kt`(웹소켓 연결·구독·재연결·PINGPONG), `KisMessages.kt`(메시지 파싱)
- Create: `app/src/main/kotlin/com/traid/market/infra/KisNightFuturesProvider.kt`, `market/infra/persistence/NightFuturesTick*.kt`
- Create: `app/src/main/resources/db/migration/V6__night_futures.sql` (`night_futures_tick(contract_code varchar primary key, price numeric, change numeric, change_rate numeric, traded_at timestamp with time zone, received_at timestamp with time zone)` — PostgreSQL·H2 호환)
- Modify: `NightFuturesNotConfigured.kt`(키 없을 때만 빈으로), `TraidProperties`(`kis(appKey, appSecret, restBaseUrl="https://openapi.koreainvestment.com:9443", wsUrl="ws://ops.koreainvestment.com:21000", masterUrl="https://new.real.download.dws.co.kr/common/master/fo_idx_code_mts.mst.zip", nightFuturesCode="")`), `application.yml`, `.env.example`, `@BlankExternalKeys`
- Modify: `GlobalIndicatorId`에 `KOREA_ETF("한국 ETF (EWY)", KR_INDEX, "$", "미국 상장 한국 ETF · 환율 포함")`를 `KOSDAQ` 다음에 추가하고 토스 ETF 목록에 `EWY`를 넣는다. `web/src/api/sample.ts`에 EWY 예시 한 장.
- Modify: `support/web` 상태 API의 출처 목록에 `한국투자증권`(KIS 설정 여부)을 더한다.
- Test: 각 클래스 테스트

**Interfaces:**
- `KisMessages.parseTicks(raw: String): List<NightFuturesTick>` — `0|H0MFCNT0|<n>|…` 형식만 받고, 49개씩 잘라 1~6번째 필드를 쓴다. `NightFuturesTick(code: String, tradedAt: LocalTime, change: BigDecimal, changeRate: BigDecimal /* 소수비율 */, price: BigDecimal)`. `futs_prdy_ctrt`는 % 단위로 보고 100으로 나눈다. 부호 코드 4·5면 change·changeRate를 음수로(이미 음수면 그대로). `isPingPong(raw)`: JSON이고 `header.tr_id == "PINGPONG"`.
- `KisFuturesMaster.nearestKospi200(zipBytes: ByteArray): String?` — cp949, 상품종류 `1`, 기초자산명 `KOSPI200`, 월물구분코드 `1`인 행의 단축코드.
- `KisNightFuturesStream` — 앱 시작 후(그리고 매일 17:50 KST) 접속키를 받고, 코드를 정하고(`nightFuturesCode` 설정값 우선, 없으면 마스터), 웹소켓에 구독한다. 끊기면 5초부터 2배씩 최대 5분 간격으로 재연결. 체결을 받으면 DB의 그 계약 한 줄을 갱신한다. 스케줄링이 꺼져 있으면(`traid.scheduling.enabled=false`) 시작하지 않는다.
- `KisNightFuturesProvider : IndexQuoteProvider` — `supports(KOSPI200_NIGHT_FUTURES)`. DB의 마지막 체결로 `IndexQuote(value=price, change, changeRate, asOf=traded_at, status, source="한국투자증권 (실시간)", configured=true)`. 체결이 없으면 `value=null`. status: 지금이 KST 18:00~06:00이면 `OPEN`, 아니면 `CLOSED`(KRX 휴장일은 다루지 않는다 — 보고서에 적기).

- [ ] **Step 1: 테스트 작성** — `parsesSingleAndMultipleRecords`, `signCodeAppliesToChange`, `changeRateIsRatio`, `ignoresNonDataFrames`, `detectsPingPong`, `picksNearestKospi200FuturesFromMaster`(cp949 픽스처는 테스트가 바이트로 만든다), `configuredCodeWinsOverMaster`, `approvalRequestUsesSecretkeyField`(MockWebServer, 본문 확인), `approvalErrorsHideSecret`, `refusesTradingPaths`, `lastTickSurvivesRestart`(DbTest: 저장 후 새 provider 인스턴스가 읽음), `nightSessionStatus`, `reconnectsWithBackoff`(재연결 지연 계산 함수 단위 테스트), `refreshesCodeDaily`, `unconfiguredWithoutKeys`, `ewyAppearsInKrIndexGroup`.
- [ ] **Step 2: 실행 → 실패 확인**
- [ ] **Step 3: 구현**
- [ ] **Step 4: `./gradlew check` 통과, `cd web && npm run check` 통과**
- [ ] **Step 5: Commit** — `git commit -m "Stream KOSPI200 night futures from KIS and add EWY"`
