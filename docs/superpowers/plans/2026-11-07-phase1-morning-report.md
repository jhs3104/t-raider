# 1단계 아침 보고서

> 초안 — 최종 검토 후 갱신

브랜치 `phase1-foundation`. 키는 전부 빈 자리로 두었고, 아무것도 push하지 않았다. 주문 기능은 없다.

## 한 일

- 저장소 작업 환경: 편집 훅(비밀값, 토스 주문 경로, 도메인 import 차단), ADR 0001~0009, 용어집.
- 백엔드 (Kotlin / Spring Boot 4.1.2, DDD 영역별 패키지, ArchUnit 경계 검사)
  - `common`: 종목 코드, 시장, 금액, 거래 시간
  - `news`: 네이버 뉴스·DART·SEC EDGAR 공시 수집(미국 뉴스 출처는 아직 없다), 중복 제거, 꺼져 있던 기간 따라잡기와 누락 가능 구간 기록
  - `market`: 토스 시세(GET과 토큰 발급만), FRED 지수·지표, 코스피 지수
  - `account`: 보유·관심 종목, 종목 목록 CSV 로더
  - `judgment`: System One 형식 모델(Jev·Kev·Laya)과 Ollama 어댑터, 모델별 기준값(기본 0.6), 월 호출 예산, 판정 기록 보존(모델 ID, 프롬프트 버전, 입력 기사 ID)
  - `evaluation`: 일봉 기준 적중률 측정 (소급 판정은 통계에서 제외)
  - `insight`: 테마 분류, 국제 정세 브리핑
  - API: 개요, 뉴스, 적중률, 상태 등
- 화면 (`web/`, Vite/React): 시장 개요, 글로벌 지표, 종목·차트, 뉴스, 정세·테마, 적중률, 상태 화면. 빨강 상승·파랑 하락, 어두운 바탕, Pretendard 셀프 호스팅.
- 실행 문서: `README.md` 실행 방법, `scripts/run-local.sh`, `scripts/run-local.ps1`, `scripts/run-fake.sh`.
- 작업마다 별도 검토를 거쳤고 Important 지적은 모두 고쳤다 (진행 원장: `.superpowers/sdd/2026-11-07-phase1-foundation/progress.md`).

## 검증 결과

| 명령 | 결과 |
|---|---|
| `JAVA_HOME=$(/usr/libexec/java_home -v 21) ./gradlew clean check` | `BUILD SUCCESSFUL in 1s`. 테스트와 컴파일 일부는 빌드 캐시(`FROM-CACHE`)에서 가져왔다. 같은 입력의 직전 통과 결과다 |
| `cd web && npm run check` | 테스트 21개 통과 (`Tests 21 passed (21)`), vite 프로덕션 빌드 성공 |
| `fake` 프로필 기동 후 `curl -s localhost:8080/api/status` | `{"sources":[{"name":"토스증권","configured":false,...` 응답 (키 없음이라 `configured:false`) |
| `curl -s localhost:8080/api/overview \| head -c 400` | `{"asOf":"2026-11-06T18:17:39Z","indices":[{"id":"NASDAQ_COMPOSITE","label":"나스닥","value":22104.3,...,"source":"시안 데이터",...` 응답 |
| 종료 확인 | 앱을 내리고 `localhost:8080`이 응답하지 않으며 내가 띄운 java 프로세스가 남지 않음을 확인했다 |

`fake` 프로필의 숫자는 "시안 데이터"다. 실제 시세가 아니다.

## 사용자가 할 일

1. 키 넣기: `.env.example`을 `.env`로 복사하고 채운다 (토스, 네이버, DART, FRED, `SEC_USER_AGENT`, Jev). 키가 비면 그 어댑터만 꺼진다.
2. PostgreSQL 16+ 설치 후 `createdb traid`. `DB_USERNAME`, `DB_PASSWORD`를 `.env`에 넣는다.
3. `app/src/main/resources/universe/kospi200.csv`, `nasdaq100.csv`를 채운다 (지금은 헤더만 있다). 비어 있으면 보유·관심 종목과 시장 키워드만 수집한다.
4. Ollama 설치, `ollama pull <모델>`, `OLLAMA_MODEL` 지정.
5. Kev 서버 띄우기 (`python -m kev.serve`), `KEV_BASE_URL` 맞추기. Kev와 14B급 Ollama 모델은 12GB VRAM에 동시에 안 올라간다.
6. Jev 얼리 액세스(대기 명단) 승인 확인. 승인 전에는 `JEV_BASE_URL`, `JEV_API_KEY`가 비어 있고 Jev 어댑터는 꺼진다.
7. 코스피200 야간선물 출처 결정 (ADR 0008). 토스는 이 지수를 주지 않는다. 지금은 "출처 미설정"으로 표시된다.
8. 화면 색 결정 두 가지:
   - 트레이딩뷰 위젯의 히트맵과 미니 카드 안의 가격·등락 글자는 상승 초록·하락 빨강이라 우리 색(상승 빨강, 하락 파랑)과 반대다. 현재 미니 카드의 추세선만 우리 색으로 칠해 놓아서(`web/src/pages/GlobalIndicators.tsx`) 한 카드 안에서 색 의미가 엇갈린다. 원장에는 추세선 사용자 지정 색을 빼서 카드를 위젯 기본 색으로 통일하는 임시 조치가 정해져 있지만 아직 적용하지 않았다(최종 수정 단계 예정). 이대로 둘지, 통일할지 정해야 한다.
   - 지수·선물 대신 대체 심볼을 썼다(원장 기준 6개. 예: 나스닥100 CFD, 반도체 ETF SOXX, VIX CFD, 달러 인덱스 CFD). 화면에 안내 문구가 붙어 있다. 맞는지 확인이 필요하다.
9. 판정 확인 관문 (설계 9절): Jev와 Kev를 한국어 기사로 직접 재서 어느 쪽을 쓸지 정한다.

## 확인이 필요한 가정

- 토스 Open API 명세는 커뮤니티가 보관한 사본을 바탕으로 했다. 공식 문서와 대조하지 않았다. 필드 이름과 경로, 일봉 `adjusted` 파라미터, 미국 일봉의 날짜 기준 시간대는 실제 키로 확인해야 한다.
- FRED는 일별 종가만 준다. 미국 지수·VIX는 장중 값이 아니라 전일 마감이다. 키가 없으면 미국 지수 칸이 비고, 적중률 평가가 시간마다 최근 30일을 다시 가져온다.
- Ollama가 내는 확률은 보정되지 않았다. 기준값 0.6은 출발점일 뿐이고, 적중률이 쌓인 뒤 모델별로 조정한다.
- 판정 모델 정확도(Jev, Kev, 한국어)는 공개 수치가 없거나 제3자 값이다. 확인 관문에서 직접 잰다.
- 판정 정체성에 프롬프트 버전을 포함한다. 같은 기사를 새 프롬프트 버전으로 다시 판정하면 새 기록이 생긴다.
- 적중률은 일봉 기준이다. 시장 전체 판정의 OPEN 기준가는 발행 전날 벤치마크 종가다 (ADR 반영).

## 남은 일

- 실제 키로 처음 돌려서 토스·네이버·DART·EDGAR·FRED 응답이 가정과 맞는지 확인한다.
- 알려진 한계 (원장의 deferred 중 실제 사용 전에 손볼 것):
  - 토스 토큰 `expires_in`이 60 이하이면 매 호출 재발급, 401을 받아도 캐시 토큰을 버리지 않는다.
  - Ollama가 꺼져 있으면 실행마다 순차 시도가 길어진다 (연속 실패 차단 없음).
  - 네이버 호출 한도 때문에 미뤄진 대상은 다시 시도되지 않는다 (누락 구간은 기록).
  - 영구히 실패하는 판정 대상이 매번 배치 자리와 예산을 쓴다.
  - 임계값을 바꾸면 이미 저장된 "판단 보류" 표시가 바뀌지 않는다.
  - 화면: 일부 필터에서 샘플 데이터가 배지 없이 보일 수 있고, 일시 장애 때 실데이터가 샘플로 바뀐다. 오류 경계가 없다. 접근성(ARIA) 보강이 필요하다.
- 설계에는 있지만 아직 안 만든 것: 보유 종목 목록 화면과 API, 종목별 적중률, 브리핑의 원문 기사 링크, 나스닥100·코스피200 자체 히트맵(뉴스 표시 포함).
- 다음 단계(2단계 자동매매)는 시작 전에 사용자와 정할 항목이 설계 12절에 있다.

## 실행 방법 요약

```bash
./scripts/run-fake.sh                 # 키 없이 화면 보기
./scripts/run-local.sh                # .env 의 키로 실행 (Windows: .\scripts\run-local.ps1)
cd web && npm install && npm run dev  # http://localhost:5173
```

자세한 설치 방법은 `README.md`.
