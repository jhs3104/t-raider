---
target: 시장 개요 (web)
total_score: 28
max_score: 40
na_heuristics: 
p0_count: 0
p1_count: 1
target_identity: "file:/Users/heesoojung/Documents/project/t-raid/web/src/pages/Overview.tsx"
target_fingerprint: "sha256:dbbad4d14bbe854cce46c7cf0bd15236fc8df27d36f4373eea653bcc7a52ba3d"
target_path: /Users/heesoojung/Documents/project/t-raid/web/src/pages/Overview.tsx
timestamp: 2026-11-06T17-58-53Z
slug: web-src-pages-overview-tsx
closed: true
---
⚠️ DEGRADED: single-context (컨트롤러 지시로 서브에이전트를 쓸 수 없음. Assessment A를 먼저 쓰고 B(검출기)를 붙였지만, 검출기 결과를 A 전에 이미 본 상태라 완전히 독립적이지 않음)

대상: 시장 개요(web/src/pages/Overview.tsx) 중심, 나머지 6개 화면 함께 확인. 1440×900, 1024×768, fake 프로필 백엔드.

## Design Health Score (Nielsen)

| # | Heuristic | Score | Key Issue |
|---|-----------|-------|-----------|
| 1 | Visibility of System Status | 3 | 칸마다 갱신 시각·연결 상태가 있음. 필터를 바꿀 때 불러오는 중 표시가 눈에 안 보임(aria-busy만) |
| 2 | Match System / Real World | 2 | 글로벌 지표의 트레이딩뷰 히트맵·숫자 색이 초록 상승·빨강 하락이라 앱 규칙과 반대. 맨 아래 각주로만 알림 |
| 3 | User Control and Freedom | 3 | 필터는 '전체'로 바로 돌아감. 관심 종목 빼기는 되돌리기 없음 |
| 4 | Consistency and Standards | 3 | 칸·칩·배지가 화면마다 같음. 히트맵 탭이 필터 칩과 같은 모양 |
| 5 | Error Prevention | 3 | 종목 코드 입력에 형식 안내만 있고 검증 없음(빈 차트로 이어짐) |
| 6 | Recognition Rather Than Recall | 3 | 판정 모델 ID가 배지 아래 이름표 없이 놓임(title로만 설명) |
| 7 | Flexibility and Efficiency | 2 | 필터가 주소에 남지 않아 화면을 옮기면 초기화. 단축키 없음 |
| 8 | Aesthetic and Minimalist Design | 3 | 촘촘하고 읽힘. 뉴스 한 건이 세 줄이라 첫 화면에 6건 정도만 보임 |
| 9 | Error Recovery | 3 | 오류 상자 + 다시 시도, 서버 꺼짐이면 예시 데이터 + 배지 |
| 10 | Help and Documentation | 3 | 칸마다 출처·뜻 문구, 적중률 '읽는 법' |
| **Total** | | **28/40** | **Good** |

## Design Specificity Verdict

LLM 판단: 틀(왼쪽 메뉴 + 칸)은 이 범주의 표준이고 Operate 화면이라 맞는 선택이다. 이 제품만의 것은 두 가지: (1) 지수 릴레이 줄(미국장 → 야간 → 국내장, 묶음 이름과 연결선) — 설계 1절의 "나스닥이 움직이면 국내장이 따라" 흐름을 그대로 보여 준다. (2) 사실과 AI 판정의 분리 — 배지·모델 ID는 왼쪽 칸, 기사 사실은 오른쪽, AI가 쓴 문장은 점선 왼쪽 선과 "근거 · 모델" 이름표. 다만 릴레이 줄의 연결선이 흐린 회색 화살표라 "흐름"이 약하게 읽힌다. 서명 동작이 아직 반쯤만 보인다.

검출기(impeccable detect, URL 7개, 1440×900): 시장 개요 32건, 뉴스 32건, 정세·테마 7, 종목 5, 적중률 8, 상태 3, 글로벌 3. 대부분 같은 원인: 11px 미만 글자(상태 칩·종목 칩·모델 ID 10.5px, `.id`가 0.92em이라 11px 안에서 10.12px), 확률 숫자 opacity 0.9로 대비 4.0~4.1:1, 입력칸 placeholder 3.7:1, 메뉴 안내문 11px, 글로벌 화면 각주 한 줄 160자. 오탐: 없음(모두 실제 렌더 값).

## Priority Issues

- **[P1] 트레이딩뷰 위젯 색이 앱 색 규칙과 반대**: 히트맵이 화면 대부분을 빨강으로 채우는데 그 빨강은 '하락'이다. 이 앱에서 빨강은 상승·호재. 알림은 페이지 맨 아래 각주뿐. 위젯은 색 설정을 받지 않는다(허용 속성 목록 확인). → 히트맵 칸 머리와 화면 머리에 경고 색 표시로 "이 위젯 색은 반대"를 바로 보이게. (clarify)
- **[P2] 접근성 기계 결함**: 11px 미만 기능 글자, 확률 대비 4.0:1, placeholder 3.7:1, 본문 건너뛰기 링크 없음, 새 탭 링크 안내 없음. → 11px 하한, opacity 제거, placeholder를 --muted로, 건너뛰기 링크, 새 탭 안내. (harden)
- **[P2] 서명 동작이 약함**: 릴레이 줄 연결선이 흐린 회색이라 흐름 방향을 말하지 않는다. → 연결선을 앞 구간의 등락 색(파랑/빨강)으로, title에 앞 구간 등락률. 사실만 쓰고 인과를 주장하지 않는다. (bolder 범위의 작은 조정)
- **[P2] 뉴스 행이 길다**: 제목·메타·근거 세 줄 + 넉넉한 여백으로 첫 화면에 6건. → 행 여백과 근거 줄 간격을 줄여 7~8건. (layout)
- **[P2] 확인하지 않은 상태**: '출처 미설정' 지수 카드, 서버 꺼짐(예시 데이터) 화면을 실제로 띄워 보지 않았다. → 요청을 막고 두 상태를 렌더링해 확인. (harden)

## Persona Red Flags

- **본인(아침 점검)**: 시장 개요에서 필터를 '보유 종목'으로 바꾸고 뉴스 화면에 갔다 오면 다시 '전체'. 매번 다시 누른다.
- **Sam(키보드·스크린리더)**: 메뉴 7개 + 관심 종목을 매 화면 Tab으로 지나야 본문. 기사 제목이 새 탭으로 열린다는 말이 없음. 10.5px 칩.
- **처음 보는 검토자**: 글로벌 지표 화면을 열면 빨강 히트맵을 보고 "다 올랐다"로 읽을 수 있다. 적중률은 처음엔 비어 있는데, 그 이유는 잘 적혀 있다.

## Minor Observations

- 메뉴의 보유 종목 안내문이 두 줄 문장이라 무겁다.
- 종목 화면에서 이름을 모르면 종목 코드가 두 번 나왔다(고침).
- 적중률 화면 위쪽 설명이 한 줄 벽처럼 길었다(아래 '읽는 법'으로 옮김).
- 상태 화면 각주가 백엔드가 하는지 확인하지 않은 우선순위 동작을 적었다(지움).

## Questions to Consider

- 오른쪽 칸에 정세와 테마를 둘 다 두는 게 맞나, 아니면 2단계 '오늘 자동매매' 자리를 위해 정세만 두고 테마는 정세·테마 화면으로 보낼까?
- 판단 보류 기사를 메인 목록에서 흐리게 둘까, 같은 무게로 둘까?
