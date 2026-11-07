---
target: 글로벌 지표 (web)
total_score: 30
max_score: 40
na_heuristics: 
p0_count: 0
p1_count: 0
target_identity: "file:/Users/heesoojung/Documents/project/t-raid/web/src/pages/GlobalIndicators.tsx"
target_fingerprint: "sha256:808ebbe8a44c11619ba198b2476e5949ffc75217106b2da09c74aea8ba5c6d26"
target_path: /Users/heesoojung/Documents/project/t-raid/web/src/pages/GlobalIndicators.tsx
timestamp: 2026-11-07T07-16-51Z
slug: web-src-pages-globalindicators-tsx
---
⚠️ DEGRADED: single-context (코디네이터 지시로 서브에이전트를 쓸 수 없음. Assessment A를 먼저 기록하고 B(검출기·오버레이)를 붙였지만, 같은 화면의 검출기 결과를 앞선 audit에서 이미 본 상태라 완전히 독립적이지 않음)

대상: 글로벌 지표(web/src/pages/GlobalIndicators.tsx, IndicatorCard.tsx, Sparkline.tsx). 1440×900, fake 프로필 백엔드. 화면 모드: Operate.

## Design Health Score (Nielsen)

| # | Heuristic | Score | Key Issue |
|---|-----------|-------|-----------|
| 1 | Visibility of System Status | 3 | 화면 위 갱신 시각, 카드마다 값의 시각, 예시 데이터·연결 끊김 배지, 뼈대. 60초마다 다시 읽는다는 사실은 어디에도 없음 |
| 2 | Match System / Real World | 3 | 단위($, 원, %, %p)와 부호, 대신 쓴 ETF 메모가 정확함. "장중"이 미국장이 닫힌 한국 낮에도 붙어 '지금 열려 있다'로 읽힐 수 있음 |
| 3 | User Control and Freedom | 3 | 읽기 전용. 새로고침 단추 하나로 충분 |
| 4 | Consistency and Standards | 3 | 카드 면·배지·묶음 이름이 시장 개요와 같음. 지수 카드는 시각을 아래, 지표 카드는 위 오른쪽에 둠(시안을 따른 차이) |
| 5 | Error Prevention | 4 | 되돌릴 수 없는 동작이나 입력이 없음 |
| 6 | Recognition Rather Than Recall | 2 | 추세선마다 덮는 기간이 다름(토스 분봉 약 2시간, 업비트·환율 24시간, 일별 30거래일)에도 모양이 같아 보이고, 기간은 마우스를 올려야만 보임. 금리 · 환율 묶음에서 한 달 선과 하루 선이 나란히 놓임 |
| 7 | Flexibility and Efficiency | 3 | 한 화면에 15개, 자동 갱신. 1440×900에서 맨 아래 줄이 잘림 |
| 8 | Aesthetic and Minimalist Design | 3 | 절제된 면과 색. 모든 카드가 같은 시각("16:07")과 같은 출처 글자를 되풀이해 각주 줄이 조금 시끄러움 |
| 9 | Error Recovery | 3 | 다시 시도 단추, 연결 끊김 때 마지막 데이터 유지. "출처 미설정"·"조회 실패" 카드는 어디서 고치는지 알려 주지 않음 |
| 10 | Help and Documentation | 3 | 아래 출처 문구가 출처·대신 쓴 ETF·시각·색을 설명. "최근 30거래일"은 모든 일별 선에 맞는 말이 아님 |
| **Total** | | **30/40** | **Good** |

## Design Specificity Verdict

**LLM assessment**: 시안의 묶음·카드 배치를 그대로 따르고, 이 제품만의 약속(빨강 상승·파랑 하락, 대신 쓴 ETF를 숨기지 않음, 값마다 시각, 예시 데이터를 숨기지 않음)이 카드 단위까지 내려와 있다. 구조 자체(묶음별 시세 카드 격자)는 시세 대시보드의 익숙한 형식이지만 Operate 화면이라 익숙함이 맞다. 놓친 기회는 추세선의 기간을 드러내지 않아 선끼리 비교가 잘못될 수 있다는 점이다.

**Deterministic scan**: 소스(tsx 3개) 0건. 화면 오버레이 10건: tiny-text 9건(카드 각주 11px, DESIGN.md의 11px 메타 규칙이라 의도된 것, 오탐으로 봄), line-length 1건(모든 화면이 함께 쓰는 `.source-note`, 약 98자).

**Visual overlays**: [Human] 탭에 detect.js를 주입해 돌렸다(콘솔 "10 anti-patterns found"). 이 세션의 자동화 브라우저라 사용자에게 보이는 탭은 아니다.

## Overall Impression

숫자와 방향이 한눈에 읽히고 사실(출처, 대신 쓴 ETF, 시각)을 숨기지 않는다. 가장 큰 기회는 추세선의 시간 축을 보이게 하는 것.

## What's Working

- 카드 하나가 값 → 등락 → 추세선 → 각주 순서로 읽히고, subgrid로 줄마다 높이가 맞아 15장을 훑기 쉽다.
- 대신 쓴 ETF와 일별 값이 각주에 늘 적혀 있어 "나스닥100 $518.40"을 지수로 착각하지 않는다.
- 상태가 다 있다: 출처 미설정, 데이터 없음, 추세선 없음, 보합 회색, 예시 데이터, 연결 끊김.

## Priority Issues

- **[P2] 추세선 기간이 보이지 않음**: 같은 묶음 안에서 30거래일 선과 24시간 선이 같은 모양으로 놓인다. 기간은 title/aria에만 있다. **Fix**: 각주에 "추세 8시간", "추세 42일"처럼 기간을 적는다. **Command**: $impeccable clarify
- **[P2] "장중"이 지금 열려 있다는 뜻으로 읽힘**: 한국 낮에 미국 ETF 카드가 "장중"이다(값은 전 거래일 종가). 계획이 "장중"/"일별" 글자를 정했으므로 이번에는 바꾸지 않고 사용자에게 묻는다. 카드 시각이 지난 날이면 날짜를 붙이는 것으로 일부 보완된다. **Command**: $impeccable clarify
- **[P3] 출처 문구가 사실과 어긋날 수 있음**: "일별 지표의 추세선은 최근 30거래일"은 모든 일별 선에 맞지 않고(시안 데이터는 48개), 60초 자동 갱신은 적혀 있지 않다. **Fix**: 개수를 빼고 각주의 "추세" 기간을 가리키게, 60초 갱신을 적는다. **Command**: $impeccable clarify
- **[P3] 비어 있는 카드에서 갈 곳이 없음**: "출처를 설정하면 표시"·"조회 실패"가 어느 키·어느 화면인지 말하지 않는다. 상태 화면은 토스·FRED만 보여 주고 업비트는 없다. **Fix**: 상태 화면에 업비트를 더한 뒤 링크(백엔드 변경이라 이번 범위 밖). **Command**: $impeccable harden

## Persona Red Flags

**Alex (Power User)**: 금리 · 환율 묶음에서 국채 3년 선(한 달)과 원/달러 선(하루)을 나란히 비교하다 기간이 다르다는 걸 모른다. 기간을 보려면 카드마다 마우스를 올려야 한다.

**Sam (Accessibility)**: 추세선 이름이 "추세선 08:17 ~ 16:07 · 점 48개"라 기간은 들리지만 방향은 등락 글자로만 전해진다(충분함). 각주 11px는 시스템 하한이다. 200% 확대(720px 폭)에서 2열로 바뀌어 넘침이 없다.

**아침의 본인(프로젝트 페르소나)**: 오전 8시에 "나스닥100 · 장중"을 보고 미국장이 아직 열려 있다고 오해할 수 있다. 카드 시각 "06:00"이 전 거래일 종가임을 알려 주는 유일한 단서다.

## Minor Observations

- 모든 카드가 같은 "16:07"을 보이면 시각 글자가 소음이 된다(값의 시각이 갈리는 실제 키에서는 의미가 있음).
- 1024 3열에서 금리 4장과 환율 2장이 섞여 묶음 안의 하위 구분(금리 / 환율)이 흐려진다.
- `.source-note` 줄 길이(약 98자)는 화면 공통 규칙이다.

## Questions to Consider

- 미국장이 닫힌 시간에는 "장중" 대신 "전 거래일 종가"라고 적어야 하지 않을까? (서버가 장 상태를 내주면 가능)
- 추세선을 모두 같은 기간(예: 최근 24시간)으로 맞추는 편이 비교에 낫지 않을까?
