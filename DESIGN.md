---
name: t-raider
description: 숫자와 판정 근거가 주인공인 개인용 시장 점검판 (1단계 정보 화면)
colors:
  ground: "#0f1012"
  rail: "#0c0d0f"
  panel: "#16171a"
  panel-raised: "#1c1d21"
  line: "#26282c"
  line-strong: "#34373c"
  text: "#e9e9e6"
  text-2: "#cfd0cc"
  muted: "#8f9197"
  faint: "#6c6e74"
  accent-lime: "#c9f26b"
  accent-ink: "#111208"
  rise-red: "#f2606b"
  fall-blue: "#5b8dff"
  caution-amber: "#e8b04a"
typography:
  page:
    fontFamily: "Pretendard Variable, Pretendard, system-ui, sans-serif"
    fontSize: "1.25rem"
    fontWeight: 700
    lineHeight: 1.3
    letterSpacing: "-0.02em"
  value:
    fontFamily: "Pretendard Variable, Pretendard, system-ui, sans-serif"
    fontSize: "1.125rem"
    fontWeight: 700
    lineHeight: 1.25
    letterSpacing: "-0.01em"
    fontFeature: "tnum"
  title:
    fontFamily: "Pretendard Variable, Pretendard, system-ui, sans-serif"
    fontSize: "0.9375rem"
    fontWeight: 700
    lineHeight: 1.4
  body:
    fontFamily: "Pretendard Variable, Pretendard, system-ui, sans-serif"
    fontSize: "0.8125rem"
    fontWeight: 400
    lineHeight: 1.5
    fontFeature: "tnum"
  label:
    fontFamily: "Pretendard Variable, Pretendard, system-ui, sans-serif"
    fontSize: "0.75rem"
    fontWeight: 500
    lineHeight: 1.45
  meta:
    fontFamily: "Pretendard Variable, Pretendard, system-ui, sans-serif"
    fontSize: "0.6875rem"
    fontWeight: 400
    lineHeight: 1.55
  identifier:
    fontFamily: "ui-monospace, SF Mono, Menlo, Consolas, monospace"
    fontSize: "11px"
    fontWeight: 400
rounded:
  tag: "5px"
  control: "8px"
  panel: "12px"
  pill: "999px"
spacing:
  s1: "4px"
  s2: "8px"
  s3: "12px"
  s4: "16px"
  s5: "20px"
  s6: "24px"
  s8: "32px"
components:
  nav-item-current:
    backgroundColor: "{colors.accent-lime}"
    textColor: "{colors.accent-ink}"
    rounded: "{rounded.control}"
    padding: "8px 10px"
  panel:
    backgroundColor: "{colors.panel}"
    rounded: "{rounded.panel}"
    padding: "12px 16px 16px"
  filter-chip:
    textColor: "{colors.muted}"
    rounded: "{rounded.pill}"
    height: "26px"
    padding: "0 11px"
  filter-chip-selected:
    backgroundColor: "rgb(201 242 107 / 0.1)"
    textColor: "{colors.accent-lime}"
    rounded: "{rounded.pill}"
  verdict-positive:
    backgroundColor: "rgb(242 96 107 / 0.14)"
    textColor: "{colors.rise-red}"
    rounded: "{rounded.tag}"
    height: "22px"
  verdict-negative:
    backgroundColor: "rgb(91 141 255 / 0.15)"
    textColor: "{colors.fall-blue}"
    rounded: "{rounded.tag}"
    height: "22px"
  button:
    textColor: "{colors.text-2}"
    rounded: "{rounded.control}"
    height: "30px"
    padding: "0 12px"
  sample-badge:
    backgroundColor: "rgb(232 176 74 / 0.12)"
    textColor: "{colors.caution-amber}"
    rounded: "{rounded.tag}"
---

# Design System: t-raider

> impeccable `document`(scan) 결과. 기준은 지은 코드다: `web/src/styles/tokens.css`, `web/src/styles/app.css`, `web/src/components/*`. 이 세션은 서브에이전트를 쓸 수 없어 documenter 역할을 같은 맥락에서 돌렸다. 정성적인 이름(북극성, 색 이름)은 사용자에게 묻지 못해 설계 문서 11절과 승인된 시안에서 골랐다(규칙 R6).

## Overview

**Creative North Star: "밤사이 릴레이 점검판"**

어젯밤 미국장에서 야간선물을 거쳐 오늘 코스피로 넘어오는 흐름을, 아침에 화면 하나로 확인하는 개인용 점검판이다. 거의 검은 바탕 위에 한 단계 밝은 칸을 1px 선으로만 나누고, 그림자와 장식은 쓰지 않는다. 화면의 주인공은 숫자(고정폭)와 판정 근거이고, 색은 뜻이 있을 때만 쓴다: 빨강은 상승·호재, 파랑은 하락·악재(국내 관례), 연두는 '지금 고른 것' 하나, 호박색은 '정상이 아닌 상태'(예시 데이터, 색 규칙이 다른 외부 위젯).

사실과 AI 판정을 섞지 않는 것이 이 시스템의 가장 중요한 약속이다. 기사·시세 같은 사실은 실선 칸과 보통 글자로, AI가 낸 판정은 배지와 모델 ID로, AI가 쓴 문장은 점선 왼쪽 선과 "근거 · 모델" 이름표로 둔다. 데이터가 보이는 칸에는 늘 작은 출처·갱신 시각 문구가 붙는다.

참고 화면(어두운 투자 리서치 대시보드)의 방향(왼쪽 고정 메뉴, 연두 포인트 하나, 촘촘한 칸, 작은 출처 문구)을 따르되, 그 제품의 색(미국식 초록 상승)과 모양은 가져오지 않았다.

**Key Characteristics:**
- 촘촘하다: 본문 13px, 메타 11px, 칸 안쪽 12–16px.
- 평평하다: 그림자 없음, 면의 밝기 차이와 1px 선으로만 깊이를 나눈다.
- 숫자는 늘 고정폭(tabular)이고, 등락에는 부호를 붙인다(+0.84%, -1.12%).
- 서명 동작: 지수 릴레이 줄. 미국장 3장 → 야간선물 → 코스피를 묶음 이름과 연결선으로 잇고, 연결선은 앞 구간의 등락 색으로 그린다.

## Colors

어두운 중성 바탕 위에 뜻이 정해진 색 넷(빨강·파랑·연두·호박)만 쓰는 절제형(Restrained) 팔레트다.

### Primary
- **연두 포인트 Lime Signal** (#c9f26b): 현재 메뉴(채움), 고른 필터 칩·탭(테두리+글자), 보유 종목 표시, 포커스 링, 보정 차트의 기대값 눈금. 그 밖에는 쓰지 않는다.

### Semantic
- **상승 빨강 Rise Red** (#f2606b): 상승 등락, 호재 판정, 상승 봉, 호재 비율 막대. 옅은 바탕은 14% 섞음.
- **하락 파랑 Fall Blue** (#5b8dff): 하락 등락, 악재 판정, 하락 봉. 옅은 바탕은 15% 섞음.
- **주의 호박 Caution Amber** (#e8b04a): '예시 데이터' 배지, 서버 연결 안 됨 점, 늦은 판정 표시, 한도 90% 이상.

### Neutral
- **바탕 Ground** (#0f1012): 본문 바탕.
- **메뉴 Rail** (#0c0d0f): 왼쪽 메뉴. 본문보다 한 단계 어둡다.
- **칸 Panel** (#16171a): 모든 데이터 칸과 지수 카드.
- **올린 칸 Panel Raised** (#1c1d21): 마우스를 올린 메뉴, 고른 구간 단추.
- **선 Line** (#26282c) / **진한 선 Line Strong** (#34373c): 칸 테두리·행 구분 / 단추·칩 테두리.
- **글자 Text** (#e9e9e6), **보조 글자 Text 2** (#cfd0cc), **흐린 글자 Muted** (#8f9197, 칸 위 5.6:1), **아주 흐린 Faint** (#6c6e74, 장식·연결선 전용).

### Named Rules
**The Korean Convention Rule.** 빨강은 오름·호재, 파랑은 내림·악재. 등락이 보이는 곳은 모두 직접 그려 이 규칙을 지킨다. 색을 바꿀 수 없는 외부 위젯은 쓰지 않는다.

**The One Lime Rule.** 연두는 '지금 고른 것'에만 쓴다. 장식이나 강조 글자에 쓰지 않는다.

**The Color Is Never Alone Rule.** 호재/악재는 색과 함께 늘 글자("호재", "악재")로 적는다.

## Typography

**Body Font:** Pretendard Variable (셀프 호스팅 `web/public/fonts/PretendardVariable.woff2`, 대체 system-ui)
**Identifier Font:** ui-monospace (모델 ID, 종목 코드 같은 식별자에만)

**Character:** 한 가족으로 제목부터 숫자까지 모두 쓴다. 굵기와 1.15 안팎의 크기 단계로 위계를 만들고, 표시용 글꼴은 쓰지 않는다.

### Hierarchy
- **Page** (700, 1.25rem/20px, -0.02em): 화면 제목.
- **Value** (700, 1.125rem/18px, 고정폭): 지수 값, 종목 현재가.
- **Title** (700, 0.9375rem/15px): 칸 제목.
- **Body** (400, 0.8125rem/13px, 1.5): 기사 제목, 표 본문.
- **Label** (500, 0.75rem/12px): 단추, 칩, 등락 숫자, 메뉴 안내문.
- **Meta** (400, 0.6875rem/11px): 출처, 갱신 시각, 칸 머리 보조 문구. 11px 아래로 내리지 않는다.

### Named Rules
**The Keep-All Rule.** 한국어는 낱말 중간에서 줄을 바꾸지 않는다(`word-break: keep-all`).

**The 11px Floor Rule.** 기능이 있는 글자(칩, 상태, 모델 ID)는 11px 아래로 내리지 않는다. 식별자 글꼴은 `max(11px, 0.92em)`.

## Layout

왼쪽 고정 메뉴(208px, 화면 높이에 붙음) + 본문(최대 1600px, 안쪽 20–24px). 본문은 위에서 아래로 쌓는다: 제목 줄 → 핵심 줄(시장 개요는 지수 릴레이) → 칸들. 간격은 4px 단위(4/8/12/16/20/24/32), 칸 사이 12px, 큰 묶음 사이 16px.

- 시장 개요: 지수 릴레이 7열 격자(카드 3 · 연결선 28px · 카드 · 연결선 · 카드) → 미국장 영향 한 줄 → [뉴스 | 오른쪽 칸 340px] → 출처 상태 한 줄.
- 1180px 이하 오른쪽 칸 300px, 1023px 이하 오른쪽 칸이 뉴스 아래로 내려가 2열, 900px 이하 메뉴가 위쪽 가로 줄로 바뀌고(종목 목록 숨김) 지수는 3열, 640px 이하 2열.
- 글로벌 지표: 묶음 4개(미국 위험 신호 → 금리 · 환율 → 국내 지수 → 원자재 · 코인)를 위에서 아래로 쌓고, 묶음마다 4열 카드 격자(1100px 이하 3열, 900px 이하 2열). 히트맵은 나중 단계.

## Elevation & Depth

그림자를 쓰지 않는다. 깊이는 면의 밝기 세 단계(Rail #0c0d0f < Ground #0f1012 < Panel #16171a < Panel Raised #1c1d21)와 1px 선으로만 나눈다. 고른 구간 단추만 안쪽 1px 선(`inset 0 0 0 1px`)을 쓴다.

**The Flat Board Rule.** 칸은 평평하다. 떠 보이게 하는 그림자, 유리, 그라데이션을 쓰지 않는다(뼈대 반짝임은 불러오는 중 표시라 예외).

## Shapes

모서리는 크기에 따라 세 가지: 칸·카드 12px, 단추·입력칸·메뉴 항목 8px, 배지·종목 칩 4–5px. 필터 칩만 알약(999px). 테두리는 늘 1px. 2px 이상 색 테두리는 쓰지 않는다(시안의 미국장 영향 줄 왼쪽 굵은 연두 선은 연두 점 + 연두 라벨로 바꿨다).

## Components

### Buttons
- **Shape:** 8px, 높이 30px, 좌우 12px.
- **Default:** 투명 바탕, 진한 선 테두리, 보조 글자. **Hover** Panel Raised 바탕 + Text. **Disabled** 45% 불투명.
- **Primary(드묾):** 연두 테두리 + 연두 글자(관심 종목 추가, 테마 후보 승인). 채운 연두 단추는 쓰지 않는다(채운 연두는 현재 메뉴 전용).
- **Loading:** `aria-busy` + 아이콘 회전(움직임 줄이기 설정이면 멈춤).

### Chips
- **Filter chip:** 알약, 높이 26px, 1px 선, 흐린 글자. **Selected** 연두 테두리 + 연두 글자 + 연두 10% 바탕(`aria-pressed`/`aria-selected`).
- **Segmented(구간 고르기):** 8px 테두리 묶음, 고른 칸은 Panel Raised + 안쪽 선, 화살표 키로 이동.
- **Symbol chip:** 4px, 높이 19px, 11px. 보유 종목은 연두 선 + "· 보유".

### Verdict Badge (서명 요소)
- 5px, 높이 22px, 최소 폭 72px, 11px 굵게. "호재 0.86"(빨강 14% 바탕), "악재 0.78"(파랑 15% 바탕), "중립 0.70"(흰 6.5% 바탕), "판단 보류 0.52"(바탕 없음 + 진한 선), "판정 대기"(점선 테두리).
- 배지 아래에 판정 모델 ID(식별자 글꼴, 11px).

### AI Note (서명 요소)
- AI가 쓴 문장(근거, 정세 요약)은 1px 점선 왼쪽 선 + "근거 · 모델ID" 또는 "요약 · 모델ID" 이름표. 평문으로만 넣는다.

### Cards / Containers
- **Panel:** 12px, Panel 바탕, 1px Line, 안쪽 12px 16px 16px. 머리에 제목(15px) + 메타(11px, 갱신 시각) + 오른쪽 링크.
- **Index card:** 12px, 안쪽 10px 12px. 이름 + 장 상태 칩 → 값(18px) → 등락 폭·등락률(색) → 출처·시각(11px). 출처가 없으면 값 자리에 "출처 미설정".
- **Indicator card (글로벌 지표):** Index card와 같은 면. 이름 + 값의 시각(오늘이면 시:분, 아니면 날짜) → 값(18px)과 등락(같은 줄, 좁으면 다음 줄) → 추세선 40px(축 없음, 1.5px 선, 등락 색: 빨강·파랑·보합 회색) → 출처 · 장중/일별 · 추세선 기간("추세 2시간", "추세 41일") · 대신 쓴 ETF(11px, 말줄임 없이 줄바꿈). 등락 색은 화면에 적는 반올림 값으로 정한다("0.00 0.00%"는 회색). 추세선과 각주는 카드 아래에 붙여 한 줄의 카드끼리 높이를 맞춘다. 출처가 꺼져 있으면 "출처 미설정", 값을 받지 못했으면 "데이터 없음".

### Inputs / Fields
- 8px, 높이 30px, Ground 바탕, 진한 선 테두리. **Focus** 2px 연두 외곽선. **Invalid** 호박 테두리 + 아래 안내 문구(`aria-invalid`, `role="alert"`).

### Navigation
- 왼쪽 메뉴 항목 8px, 안쪽 8px 10px, 보조 글자. **Hover** Panel Raised. **Current** 연두 채움 + 진한 글자 + 굵게(`aria-current="page"`). 900px 이하에서는 위쪽 가로 줄.
- 메뉴 아래: 보유 종목, 관심 종목(이름 + 코드), 맨 아래 서버 연결 상태(연두 점 = 연결됨, 호박 점 = 예시 데이터).

### Index Relay (서명 요소)
- 지수 카드를 시간 순서로 잇는 줄. 묶음 이름(미국장 / 야간 / 국내장, 11px + 가는 선)과 28px 화살표 연결선. 연결선 색 = 바로 앞 구간(나스닥, 야간선물)의 등락 색. 출처가 없으면 흐린 회색.

## Do's and Don'ts

### Do:
- **Do** 데이터 칸마다 출처와 마지막 갱신 시각을 11px 메타로 적는다.
- **Do** 비어 있는 이유를 적는다: "출처 미설정", "판정 대기", "아직 정리된 정세가 없습니다".
- **Do** 판정에는 늘 모델 ID와 확률을 붙이고, AI 문장에는 점선 선과 이름표를 붙인다.
- **Do** 서버에 닿지 못하면 예시 데이터를 보여 주되 호박색 "예시 데이터" 배지를 붙인다.
- **Do** 등락 숫자에는 부호와 고정폭 숫자를 쓴다(+0.84%, -1.12%).

### Don't:
- **Don't** 빨강을 하락이나 경고에 쓰지 않는다(이 앱에서 빨강은 상승·호재다). 경고는 호박색.
- **Don't** 지수 카드에 차트를 넣지 않는다(설계 11절). 차트는 종목 화면에서.
- **Don't** 기사 제목, 요약, LLM 근거를 HTML로 해석하지 않는다(`dangerouslySetInnerHTML` 금지).
- **Don't** 2px 이상 색 테두리, 그림자, 그라데이션 글자, 유리 효과를 쓰지 않는다.
- **Don't** 1단계 화면에 매수·매도를 부추기는 단추나 문구를 두지 않는다.
