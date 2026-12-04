# 외부 API 메모

구현할 때 참고하는 외부 API 사실 모음이다. 2026-11-07에 확인했다. 출처를 함께 적었고, 확인하지 못한 것은 "미확인"으로 적었다. 실제 키를 넣고 처음 호출할 때 응답을 다시 대조한다.

## 토스증권 Open API

출처: 커뮤니티가 보관한 OpenAPI 명세 v1.2.14(github.com/BEOKS/tossinvest-skill `references/openapi.json`), AlgoLab 블로그. 공식 포털은 developers.tossinvest.com.

- Base URL: `https://openapi.tossinvest.com`
- 토큰: `POST /oauth2/token`, 본문 `application/x-www-form-urlencoded`, `grant_type=client_credentials`, `client_id`, `client_secret`. 응답 `{access_token, token_type:"Bearer", expires_in}`(초). refresh token 없음. **클라이언트당 유효 토큰은 1개이고 재발급하면 이전 토큰이 즉시 무효가 된다.** 만료 전까지 재사용한다.
- 모든 응답은 `{"result": ...}`로 감싼다(토큰 응답 제외). 숫자는 전부 문자열(decimal)이다. enum은 모르는 값이 와도 깨지지 않게 받는다.
- 계좌 헤더: `X-Tossinvest-Account: <accountSeq>`(정수). `GET /api/v1/accounts` → `result[] {accountNo, accountSeq, accountType}`.
- `GET /api/v1/prices?symbols=005930,AAPL`(최대 200) → `result[] {symbol, timestamp|null, lastPrice, currency}`. 전일 대비 값은 없다. 등락은 일봉 캔들의 전일 종가로 계산한다.
- `GET /api/v1/candles?symbol=&interval=1m|1d&count<=200&before=&adjusted=` → `result {candles[] {timestamp(봉 시작), openPrice, highPrice, lowPrice, closePrice, volume, currency}, nextBefore|null}`. 최신 봉부터 반환. `before`의 `+`는 `%2B`로 인코딩.
- `GET /api/v1/market-indicators/prices?symbols=KOSPI,KOSDAQ` → `result[] {symbol, timestamp|null, lastPrice}`. **지원 심볼 8종: `KOSPI`, `KOSDAQ`, `KR_BOND_2Y`, `KR_BOND_3Y`, `KR_BOND_5Y`, `KR_BOND_10Y`, `KR_BOND_20Y`, `KR_BOND_30Y`.** 미국 지수와 야간선물은 없다.
- `GET /api/v1/market-indicators/{symbol}/candles?interval=1m|1d&count&before` → 위 캔들과 같은 형태(통화 필드 없음). 분봉은 KOSPI·KOSDAQ만.
- 일봉의 `timestamp`는 그 시장 날짜의 자정(봉 시작)이고, UTC로 온다(2026-12-04 앱을 거쳐 확인).
  - 국내 종목 `005930`: `2026-12-02T15:00:00Z` = 12월 3일 봉. 지표 `KR_BOND_3Y`도 같은 모양이다. 그 시장 시간대로 바꾼 날짜가 봉의 날짜다.
  - 미국 `SPY`(`/api/v1/candles?symbol=SPY&interval=1d`로 받아진다): `2026-12-03T05:00:00Z` = 뉴욕 12월 3일 봉(겨울 05:00Z, 서머타임이면 04:00Z일 것이다).
  - 국내 종목은 08:00 KST부터 그날 봉이 생긴다(08:16에 12월 4일 봉, 거래량 127만). 장 시작 전 대체거래소(NXT) 거래로 보인다. 진행 중인 봉이므로 완결 일봉만 쓰는 곳은 오늘 봉을 빼야 한다. 완결된 날의 종가가 KRX 15:30 종가인지 NXT 마감가인지는 확인하지 않았다.
  - KOSPI 지표 일봉 자체는 앱이 내놓는 곳이 없어 직접 보지 못했다. 같은 엔드포인트의 `KR_BOND_3Y` 일봉으로 갈음했다.
- `GET /api/v1/market-calendar/KR?date=` → `result {today, previousBusinessDay, nextBusinessDay}`, 각 `{date, integrated: 세션|null}`. 세션은 `preMarket`, `regularMarket{startTime, endTime}`, `afterMarket` 등. 모든 시간 KST.
- `GET /api/v1/market-calendar/US?date=`(미국 현지 날짜) → 각 날짜에 `dayMarket`, `preMarket`, `regularMarket`, `afterMarket`(휴장이면 모두 null). 시간은 KST. 예: 정규장 22:30~05:00(서머타임).
- `GET /api/v1/exchange-rate?baseCurrency=USD&quoteCurrency=KRW` → `result {rate, midRate, basisPoint, rateChangeType, validFrom, validUntil}`. `dateTime`(ISO 8601 오프셋 시각)을 더하면 그 시각의 환율이다(글로벌 지표의 24시간 전 값에 쓴다).
- `GET /api/v1/holdings` (계좌 헤더 필수) → `result {totalPurchaseAmount{krw,usd}, marketValue, profitLoss, dailyProfitLoss, items[] {symbol, name, marketCountry, currency, quantity, lastPrice, averagePurchasePrice, ...}}`. rate는 소수비율(0.1077 = 10.77%).
- `GET /api/v1/stocks?symbols=` → `result[] {symbol, name, englishName, market(KOSPI|KOSDAQ|NYSE|NASDAQ|AMEX|...), securityType, status, currency, ...}`.
- 주문 계열(`/api/v1/orders*`, `/api/v1/conditional-orders*`)은 **1단계에서 절대 호출하지 않는다.**
- 호출 한도(AlgoLab 인용): 차트 20/s, 시세 15/s, 주문 10/s, 주문조회 6/s(09:00~09:10 3/s), 계좌 1/s, 자산 5/s. 사전 공지 없이 바뀔 수 있다.
- 종목 코드: 국내 6자리(예 `005930`), 미국 티커(예 `AAPL`).

## FRED (미국 지수 일별 종가)

출처: api.stlouisfed.org 문서. API 키 필요(무료).

- `GET https://api.stlouisfed.org/fred/series/observations?series_id=SP500&api_key=KEY&file_type=json&sort_order=desc&limit=10`
- 응답 `{observations: [{date:"YYYY-MM-DD", value:"6712.80"}]}`. 휴장일 값은 `"."`이므로 건너뛴다.
- 시리즈: `NASDAQCOM`(나스닥 종합), `SP500`, `NASDAQ100`. 일별 종가라서 "어젯밤 미국장 마감" 용도로만 쓴다. 장중 값은 아니다.

## 코스피200 야간선물 (한국투자증권 Open API)

출처: 한국투자증권 공식 저장소 github.com/koreainvestment/open-trading-api (`examples_llm/kis_auth.py`, `examples_llm/auth/auth_ws_token`, `examples_llm/domestic_futureoption/krx_ngt_futures_ccnl`, `kis_devlp.yaml`, `stocks_info/domestic_index_future_code.py`), 2026-11-07 확인. 실제 키로는 아직 호출하지 않았다.

- 토스 API에는 선물이 없다. KRX 야간파생시장(2025-06-09 개시, 18:00~익일 06:00)의 코스피200 선물은 한투 웹소켓으로 받는다.
- 실전 REST 도메인 `https://openapi.koreainvestment.com:9443`, 실전 웹소켓 `ws://ops.koreainvestment.com:21000`(모의 `31000`, 모의에서 야간 데이터 지원은 미확인).
- 웹소켓 접속키: `POST {REST}/oauth2/Approval`, JSON 본문 `{"grant_type":"client_credentials","appkey":"…","secretkey":"…"}`(시크릿 필드 이름이 `secretkey`다) → `{"approval_key":"…"}`. 24시간 쓴다. 접근 토큰(`/oauth2/tokenP`)은 필요 없다.
- 구독 메시지(웹소켓으로 보내는 JSON): `{"header":{"approval_key":"…","custtype":"P","tr_type":"1","content-type":"utf-8"},"body":{"input":{"tr_id":"H0MFCNT0","tr_key":"<종목코드>"}}}`. `tr_type` `"1"` 등록, `"2"` 해제.
- 받는 메시지:
  - 데이터: 첫 글자가 `0`(평문) 또는 `1`(암호문)인 문자열 `0|H0MFCNT0|<건수>|<값^값^…>`. 값은 `^`로 나뉘고, 건수가 2 이상이면 레코드가 이어 붙는다(레코드당 49개). 체결 시세는 평문(`0`)이다.
  - 그 밖은 JSON. `header.tr_id`가 `PINGPONG`이면 받은 그대로 퐁(pong) 프레임으로 돌려준다.
- `H0MFCNT0`(KRX 야간선물 실시간 체결) 필드 순서(49개): `futs_shrn_iscd`(종목코드), `bsop_hour`(HHMMSS), `futs_prdy_vrss`(전일 대비), `prdy_vrss_sign`(대비 부호), `futs_prdy_ctrt`(전일 대비율, % 단위로 추정 — 실키로 확인), `futs_prpr`(현재가), `futs_oprc`, `futs_hgpr`, `futs_lwpr`, `last_cnqn`, `acml_vol`, … , `dynm_mxpr`, `dynm_llam`, `dynm_prc_limt_yn`. 1~6번째만 쓴다. 부호 코드는 한투 관례상 1 상한, 2 상승, 3 보합, 4 하한, 5 하락(확인 필요).
- 종목코드: 지수선물옵션 마스터 `https://new.real.download.dws.co.kr/common/master/fo_idx_code_mts.mst.zip`(키 없음, zip 안 `fo_idx_code_mts.mst`, cp949, `|` 구분). 열: 상품종류|단축코드|표준코드|한글종목명|ATM구분|행사가|월물구분코드|기초자산 단축코드|기초자산명. 코스피200 선물은 상품종류 `1`, 기초자산명 `KOSPI200`이고 월물구분코드 `1`이 최근월이다(2026-11-07 기준 `1|A01612|KR4A016C0004|F 202612| |00000.00|1|2001|KOSPI200`). 야간 체결의 `tr_key`가 이 단축코드(`A01612`)와 같은지는 실키로 확인해야 한다(공식 예제는 옛 형식 `101W9000`을 쓴다).
- 주문·잔고 계열(`/uapi/…/trading/…`)은 호출하지 않는다.

## 국내 종목 마스터 (한국투자증권, 키 없음)

출처: 파일을 직접 내려받아 확인(2026-11-08). 필드 위치는 공식 저장소 `stocks_info/kis_kospi_code_mst.py`와 같은 방식(뒷부분 고정 길이를 잘라 냄).

- `GET https://new.real.download.dws.co.kr/common/master/kospi_code.mst.zip`(약 120KB). zip 안에 `kospi_code.mst` 하나, cp949, 줄마다 한 종목, 2,570줄.
- 줄 = 앞부분 + 뒷부분. 뒷부분은 줄 끝에서 227자 고정(줄바꿈 제외). 앞부분은 단축코드(0~9, 공백 채움) | 표준코드(9~21) | 한글 종목명(나머지, 공백 채움).
- 뒷부분 첫 2자가 증권 그룹 코드다. 2026-11-08 분포: 주식 `ST` 912, ETF `EF` 1,185, ETN `EN` 363, 수익증권 `BC` 75, 리츠 `RT` 23, 워런트 `SW`·`SR` 5, 외국주식 `FS` 1, 주식예탁증서 `DR` 1, 기타 `PF`·`IF`·`MF`.
- 예: `000660 … SK하이닉스 … ST…`, `005930 … 삼성전자 … ST…`, `005935 … 삼성전자우 … ST…`(우선주도 `ST`).
- 코스닥은 `https://new.real.download.dws.co.kr/common/master/kosdaq_code.mst.zip`(약 100KB, 1,832줄). 형식은 코스피와 같고 뒷부분만 221자다. 2026-11-10 확인: 그룹 코드는 `ST` 1,812, `FS` 11, `DR` 9뿐이다. 앱은 코스피와 합쳐 국내(KR)로 저장한다.

## 해외 종목 마스터 (한국투자증권, 키 없음)

출처: 파일을 직접 내려받아 확인(2026-11-08).

- `GET https://new.real.download.dws.co.kr/common/master/nasmst.cod.zip`(약 158KB). zip 안에 `NASMST.COD` 하나, cp949, 탭 구분 24열, 5,272줄.
- 열(0부터): 0 국가(`US`), 2 거래소(`NAS`), 4 티커, 5 거래소+티커(`NASNVDA`), 6 한글명, 7 영문명, 8 종류(`2` 주식 3,944, `3` ETF 1,328), 9 통화, 12 기준가로 보이는 값.
- 예: `AAPL` 애플 `APPLE INC` 2, `NVDA` 엔비디아 `NVIDIA CORP` 2, `SOXX` (한글명 자리에 영문) 3.
- 한국어 기사는 한글명("엔비디아")으로 쓰므로 한글명으로 맞춘다.

### 거래소별 마스터 (2026-11-10 직접 내려받아 확인)

- `GET https://new.real.download.dws.co.kr/common/master/kosdaq_code.mst.zip`: zip 안에 `kosdaq_code.mst` 하나, 1,832줄. 코스피 마스터와 같은 모양이고 **뒷부분이 221자**다(코스피는 227자). 뒷부분 첫 2자 그룹 코드 분포(앞 3,000줄): `ST` 1,812, `FS` 11, `DR` 9. 스팩은 이름에 "스팩"이 들어 있다.
- `GET https://new.real.download.dws.co.kr/common/master/nysmst.cod.zip`(약 89KB): `NYSMST.COD` 하나, 2,826줄, 전 줄 24열. 열 2 거래소 `NYS`, 3 `뉴욕`, 4 티커, 5 `NYS`+티커, 6 한글명, 7 영문명, 8 종류(`2` 주식 2,446, `3` ETF 380). 나스닥과 열 배치가 같다.
- `GET https://new.real.download.dws.co.kr/common/master/amsmst.cod.zip`(약 134KB): `AMSMST.COD` 하나, 4,797줄, 전 줄 24열. 열 2 거래소 `AMS`, 종류 `2` 주식 287, `3` ETF 4,510. 나스닥과 열 배치가 같다.
- 티커에 `/`가 들어간 유닛·워런트 줄(`AAC/UN` 등)이 주식(종류 2)으로 섞여 있다. `Symbol`이 받지 못하는 코드는 건너뛴다.
- 같은 티커가 여러 파일에 있을 수 있어 합칠 때 앞에 둔 거래소가 이긴다(나스닥, NYSE, AMEX 순).

## 네이버 검색 API (뉴스)

- `GET https://openapi.naver.com/v1/search/news.json?query=&display=100&start=1&sort=date`
- 헤더: `X-Naver-Client-Id`, `X-Naver-Client-Secret`
- `display` 최대 100, `start` 최대 1000. 즉 검색어당 최신 1,100건 안쪽까지만 넘겨 볼 수 있다. 하루 호출 한도 25,000.
- 응답 `{lastBuildDate, total, start, display, items[] {title, originallink, link, description, pubDate}}`. `title`·`description`에 `<b>` 태그와 HTML 엔티티(`&quot;` 등)가 들어 있다. `pubDate`는 RFC 1123(예 `Mon, 26 Sep 2016 07:50:00 +0900`).

## DART Open API (국내 공시)

- `GET https://opendart.fss.or.kr/api/list.json?crtfc_key=&bgn_de=YYYYMMDD&end_de=YYYYMMDD&page_no=1&page_count=100`
- 응답 `{status, message, page_no, page_count, total_count, total_page, list[] {corp_cls, corp_name, corp_code, stock_code, report_nm, rcept_no, flr_nm, rcept_dt, rm}}`. `status` `"000"` 정상, `"013"` 조회된 데이터 없음, 그 밖은 오류.
- `corp_code` 없이 조회하면 기간이 최대 3개월이다. 전체 공시를 받아 `stock_code`가 수집 대상인 것만 남긴다.
- `page_count`는 1~100(기본 10). 오류 `status` 가운데 `020`은 "요청 제한을 초과하였습니다. 일반적으로는 20,000건 이상의 요청에 대하여 이 에러 메시지가 발생되나, 요청 제한이 다르게 설정된 경우에는 이에 준하여 발생됩니다."이다. 하루 단위인지, 키 단위인지는 이 안내에 없다(FAQ "오픈API 이용한도는 어떻게 되나요?"는 읽지 못했다). 그 밖에 `010` 등록되지 않은 키, `011` 사용할 수 없는 키, `800` 시스템 점검, `900` 정의되지 않은 오류. 출처: https://opendart.fss.or.kr/guide/detail.do?apiGrpCd=DS001&apiId=2019001 (2026-12-04 확인).
- 원문 링크: `https://dart.fss.or.kr/dsaf001/main.do?rcpNo={rcept_no}`

## SEC EDGAR (미국 공시)

- 티커→CIK: `GET https://www.sec.gov/files/company_tickers.json` → `{"0": {cik_str, ticker, title}, ...}`
- 제출 목록: `GET https://data.sec.gov/submissions/CIK{10자리 0채움}.json` → `filings.recent {accessionNumber[], filingDate[], acceptanceDateTime[], form[], primaryDocument[], primaryDocDescription[]}`(같은 인덱스끼리 한 건).
- 원문 링크: `https://www.sec.gov/Archives/edgar/data/{cik}/{accessionNumber에서 '-' 제거}/{primaryDocument}`
- **`User-Agent`에 회사명/이름과 연락처를 넣어야 한다.** 값은 사용자가 설정에 넣는다. 초당 10회 이하.

## 판정 모델: System One 형식 (Jev, Kev, Laya 공통)

출처: Laya README, Kev README.

- `POST {baseUrl}/v1/systemone`, `Content-Type: application/json`, 키가 있으면 `Authorization: Bearer <key>`.
- 요청: `{"state": {...자유 객체...}, "questions": {"<id>": {"type": "choice", "instructions": "<질문>", "criteria": {"<라벨>": "<설명>", ...}}}}`
- 응답: `{"answers": {"<id>": {"type": "choice", "choice": "<라벨>", "confidence": 0.21, "probabilities": {"<라벨>": 0.47, ...}}}, "usage": {...}}`
- 라벨에 `true`/`false`, `yes`/`no` 같은 불리언 단어를 쓰지 않는다(Laya README: 모델이 설명 대신 라벨을 따를 수 있음).
- `confidence` 계산은 모델마다 다르다. 기준값은 `probabilities`의 선택 라벨 확률로 판단하고 모델별로 따로 둔다.
- Jev: TypeSafe AI 호스팅, 얼리 액세스. 출처: 사용자가 붙여 준 TypeSafe 문서 예시(2026-11-08).
  - `POST https://api.typesafe.ai/v1/systemone`, `Authorization: Bearer <JEV_API_KEY>`. 따라서 `JEV_BASE_URL=https://api.typesafe.ai`.
  - 본문 최상위에 `"model": "jev-latest"`를 넣는다. 나머지(`state`, `questions`)는 공통 형식과 같다. 문서 예시의 `state`는 문자열이고 질문 `type`은 `"noul"`이었다. 객체 `state`와 `"choice"` 질문이 되는지는 실키로 확인해야 한다.
  - 키 없이 호출하면 올바른 경로는 403, 틀린 경로는 404를 준다(2026-11-08 확인).
- Kev: `python -m kev.serve`로 띄운다(Apple Silicon은 MLX, NVIDIA는 CUDA). 포트는 설정값.
- Laya: `pip install "laya[serve]"` 후 `laya-serve`. 기본 포트 8000(README 예시).

## Ollama

- `POST {baseUrl}/api/chat` 본문 `{"model": "...", "messages": [{"role":"system","content":...},{"role":"user","content":...}], "stream": false, "format": <JSON Schema 객체>}`
- 응답 `{"message": {"role":"assistant","content":"<format에 맞는 JSON 문자열>"}, ...}`
- 기본 주소 `http://localhost:11434`. 모델 이름은 설정값.
- 임베딩(ADR-0030, 사건 묶기 cluster-v2): `POST {baseUrl}/api/embed` 본문 `{"model": "bge-m3", "input": ["문자열", ...], "keep_alive": "30m"}` → `{"embeddings": [[...], ...]}`. `bge-m3`는 1024차원이다(2026-12-01 이 기계에서 직접 호출해 확인).
  - Spring AI 2.0.3(`spring-ai-ollama`의 `OllamaApi.EmbeddingsRequest`·`EmbeddingsResponse`·`OllamaEmbeddingModel`, jar 소스와 `OllamaEmbeddingTest`로 확인): 요청에는 위 키에 더해 빈 `"options": {}`가 간다. `truncate`, `dimensions`는 값이 없으면 보내지 않는다(이 앱은 보내지 않는다). 응답에서 `model`, `embeddings`, `total_duration`, `load_duration`, `prompt_eval_count`를 읽고 `embeddings`를 `input` 순서대로 대응시킨다. `OllamaEmbeddingModel`은 `RetryTemplate`을 쓰지 않아 실패하면 요청 한 번으로 끝난다.

## 업비트 Open API (코인 시세, 키 없음)

출처: 2026-11-07 실제 호출로 확인.

- 현재가: `GET https://api.upbit.com/v1/ticker?markets=KRW-BTC,KRW-ETH` → 배열 `[{market, trade_price, prev_closing_price, signed_change_price, signed_change_rate, change("RISE"|"EVEN"|"FALL"), timestamp(ms), trade_date_kst, trade_time_kst, ...}]`. 숫자는 JSON 숫자. `signed_change_rate`는 소수비율.
- 분봉: `GET https://api.upbit.com/v1/candles/minutes/{unit}?market=KRW-BTC&count=200` (unit 1·3·5·10·15·30·60·240) → 최신 먼저 `[{candle_date_time_utc, candle_date_time_kst, opening_price, high_price, low_price, trade_price(종가), timestamp, ...}]`.
- 일봉: `GET https://api.upbit.com/v1/candles/days?market=KRW-BTC&count=30` → 같은 형태에 `prev_closing_price, change_price, change_rate`가 더 있다.
- 가격은 원화다. 공개 API 요청 한도가 있으니 짧게 캐시해서 쓴다.

## FRED 추가 시리즈 (글로벌 지표용)

- `VIXCLS`(VIX 종가), `DGS10`(미 10년물), `DGS2`(미 2년물). 응답 형식은 위 FRED 절과 같다. 값이 `"."`인 날은 건너뛴다. 일별 값이라 카드에 "일별"로 표시한다.

## 한국투자증권 해외지수·원자재·금리 시세 (REST)

출처: 공식 저장소 `examples_llm/kis_auth.py`, `examples_llm/overseas_stock/inquire_daily_chartprice`, `inquire_time_indexchartprice`(+ `chk_` 파일의 필드 목록), 해외지수 마스터 `https://new.real.download.dws.co.kr/common/master/frgn_code.mst.zip`(cp949). 2026-11-08 확인, 실키로는 아직 호출하지 않았다.

- 접근 토큰: `POST {REST}/oauth2/tokenP`, JSON `{"grant_type":"client_credentials","appkey":"…","appsecret":"…"}` → `access_token`, `access_token_token_expired`(만료 시각 "YYYY-MM-DD HH:MM:SS"), `expires_in`. 하루 동안 유효하고, **1분에 한 번만 새로 발급**된다. 메모리에 두고 만료 전까지 재사용한다.
- 공통 헤더: `authorization: Bearer <token>`, `appkey`, `appsecret`, `tr_id`, `custtype: P`, `content-type: application/json; charset=utf-8`. GET은 쿼리 파라미터.
- 기간별 시세(일·주·월·년): `GET /uapi/overseas-price/v1/quotations/inquire-daily-chartprice`, `tr_id=FHKST03030100`. 파라미터 `FID_COND_MRKT_DIV_CODE`(`N` 해외지수, `X` 환율, `I` 국채, `S` 금선물), `FID_INPUT_ISCD`, `FID_INPUT_DATE_1`·`FID_INPUT_DATE_2`(YYYYMMDD), `FID_PERIOD_DIV_CODE`(`D`). 응답 `output1`(현재: `ovrs_nmix_prpr` 현재가, `ovrs_nmix_prdy_vrss` 전일 대비, `prdy_vrss_sign`, `prdy_ctrt` 전일 대비율(%로 추정), `ovrs_nmix_prdy_clpr` 전일 종가, `hts_kor_isnm`), `output2`(배열: `stck_bsop_date`, `ovrs_nmix_prpr`(종가), `ovrs_nmix_oprc`, `ovrs_nmix_hgpr`, `ovrs_nmix_lwpr`, `acml_vol`, `mod_yn`).
- 해외지수 분봉: `GET /uapi/overseas-price/v1/quotations/inquire-time-indexchartprice`, `tr_id=FHKST03030200`. 파라미터 `FID_COND_MRKT_DIV_CODE`(`N`), `FID_INPUT_ISCD`, `FID_HOUR_CLS_CODE`(`0` 정규장), `FID_PW_DATA_INCU_YN`(`Y`). `output2` 행: `stck_bsop_date`, `stck_cntg_hour`(HHMMSS, 현지 시각으로 추정), `optn_prpr`(현재가), `optn_oprc`, `optn_hgpr`, `optn_lwpr`, `cntg_vol`.
- 해외지수 마스터에서 찾은 항목(앞의 한 글자는 마스터 분류로 보이며 실제 `FID_INPUT_ISCD`는 그 뒤 문자열로 추정 — 공식 예제는 `SPX`, `.DJI`): 나스닥 종합 `COMP`, 나스닥100 `NDX`, S&P500 `SPX`, 필라델피아 반도체 `SOX`, VIX `VIX`, E-mini S&P500 선물 `EDNH`(?), WTI 근월 `WTIF`(분류 C), COMEX 금 `NYGOLD`(분류 C), 원/달러 `FX@KRW`(분류 X), 미국 10년 T-NOTE 수익률 `Y0202`(분류 B). **실키로 첫 호출 때 코드 형식을 확인한다.** 코드는 설정값으로 둬서 코드 수정 없이 바꿀 수 있게 한다.
- 마스터에서 찾지 못한 것: 미 2년물, 달러 인덱스(DXY).

구현 메모(2026-11-08): `KisRestClient`가 위 API를 쓴다. 토큰은 만료 10분 전까지 재사용하고, 발급 시도 사이에 60초를 둔다(401이면 토큰을 버리고 한 번만 다시 시도하되 발급 제한에 걸리면 실패한다). 코드와 시장 구분 코드 기본값은 `TraidProperties.Kis.codes`(나스닥 `COMP`/`N`, S&P500 `SPX`/`N`, 나스닥100 `NDX`/`N`, SOX `SOX`/`N`, VIX `VIX`/`N`, WTI `WTIF`/`S`, 금 `NYGOLD`/`S`, 미 10년 `Y0202`/`I`)에 있고 설정으로 바꾼다. 원자재의 시장 구분(`S`)과 분봉 시각의 시간대(뉴욕으로 가정)는 **실키로 확인하지 않았다**. 실패하거나 키가 없으면 FRED·토스 ETF로 내려간다.

## 한국투자증권 뉴스 (REST, 경제·증시 뉴스 제목)

출처: 공식 저장소 `examples_llm/domestic_stock/news_title`, `examples_llm/overseas_stock/news_title`, `examples_llm/overseas_stock/brknews_title`(+ `chk_` 필드 목록). 2026-11-09 확인, 실키로는 아직 호출하지 않았다. 인증·헤더는 위 "해외지수·원자재·금리 시세" 절과 같다(접근 토큰).

- 국내 종합 시황·공시(제목): `GET /uapi/domestic-stock/v1/quotations/news-title`, `tr_id=FHKST01011800`. 파라미터 `FID_NEWS_OFER_ENTP_CODE`, `FID_COND_MRKT_CLS_CODE`, `FID_INPUT_ISCD`(종목, 비우면 전체로 추정), `FID_TITL_CNTT`, `FID_INPUT_DATE_1`(YYYYMMDD), `FID_INPUT_HOUR_1`(HHMMSS), `FID_RANK_SORT_CLS_CODE`, `FID_INPUT_SRNO`. 예제 값: `'2'`, `'00'`, `'005930'`, `''`, `'20231010'`, `'090000'`, `'01'`, `'1'`. 응답 `output` 배열: `cntt_usiq_srno`(내용 조회용 일련번호), `news_ofer_entp_code`, `data_dt`(작성일자), `data_tm`(작성시간), `hts_pbnt_titl_cntt`(제목), `news_lrdv_code`(대분류), `dorg`(자료원), `iscd1`~`iscd5`(관련 종목코드). 연속 조회는 응답 헤더 `tr_cont`(`M`이면 다음 있음)를 따른다. 원문 웹 링크는 없다.
- 해외뉴스 종합(제목): `GET /uapi/overseas-price/v1/quotations/news-title`, `tr_id=HHPSTH60100C1`. 파라미터 `INFO_GB`, `CLASS_CD`, `NATION_CD`(공백 전체, `US` 미국), `EXCHANGE_CD`, `SYMB`, `DATA_DT`, `DATA_TM`, `CTS`(다음 키). 예제는 모두 빈 값으로 부른다. 응답 행: `news_key`, `data_dt`, `data_tm`, `class_cd`, `class_name`, `source`(자료원), `nation_cd`, `exchange_cd`, `symb`, `symb_name`, `title`. 원문 웹 링크는 없다.
  - 미확인(실키로 호출한 적 없음, 코드 주석과 같다): 응답 행 배열의 이름(문서에 없어 `outblock1`·`output` 순으로 찾는다), 제목 언어(한국어로 본다), 다음 쪽 요청 방식(직전 쪽의 가장 오래된 작성 시각을 date·hour로 넘기고 continuation=true). 정규장 분봉의 시각은 거래소 현지 시각으로 추정한다.
- 해외 속보(제목): `GET /uapi/overseas-price/v1/quotations/brknews-title`, `tr_id=FHKST01011801`, 응답 필드는 국내 시황·공시와 같은 모양(`iscd1`~`iscd10`).
- 작성 시각의 시간대는 KST로 추정한다(실키로 확인).

## 연합뉴스 RSS (경제·마켓, 키 없음)

출처: 2026-11-09 실제 호출로 확인.

- `https://www.yna.co.kr/rss/economy.xml`(경제), `https://www.yna.co.kr/rss/market.xml`(마켓+). RSS 2.0, 각 최신 120건. 두 피드에 같은 기사가 겹칠 수 있다.
- `item`: `title`, `link`(원문, 예 `https://www.yna.co.kr/view/AKR…`), `description`(앞부분 요약), `pubDate`(RFC 1123, +0900), `guid`(= link).

## 지수 구성 종목 (히트맵)

출처: 각 발행사가 공개한 ETF 보유 종목 파일. 2026-11-10에 curl로 한 번씩 내려받아 확인했다. HTML 페이지는 긁지 않는다.

- **S&P500 (확인함):** State Street(SPDR) 일별 보유 종목 xlsx. `GET https://www.ssga.com/library-content/products/fund-data/etfs/us/holdings-daily-us-en-spy.xlsx` → 200, `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`, 약 54KB. 키·쿠키 없이 받아진다(curl 기본이나 `t-raider/1.0` User-Agent 모두 200).
  - 시트 1개. 1행 `Fund Name:`, 2행 `Ticker Symbol:`, 3행 `Holdings:` / `As of 09-Nov-2026`, 5행 머리글 `Name, Ticker, Identifier, SEDOL, Weight, Sector, Shares Held, Local Currency`, 6행부터 종목(505줄) 뒤에 면책 문구. 문자열은 공유 문자열(`t="s"`), 숫자는 `t="n"`.
  - `Weight`는 퍼센트 숫자(`7.857311` = 7.857%, 합 약 100). **`Sector` 열은 모든 줄이 `-`라서 업종은 이 파일에 없다.** 티커 `-`(현금 등)나 `2602335D` 같은 비중 3e-6의 번호형 줄이 섞여 있다.
  - 업종은 SPDR 업종 ETF 11개의 같은 형식 파일로 구한다: 주소의 `spy`를 `xlk`(정보기술) `xlv`(헬스케어) `xlf`(금융) `xly`(경기소비재) `xlp`(필수소비재) `xle`(에너지) `xli`(산업재) `xlb`(소재) `xlre`(부동산) `xlu`(유틸리티) `xlc`(커뮤니케이션서비스)로 바꾼다. 전부 200. 각 종목은 한 업종 ETF에 들어 있다.
- **코스피200 (확인함, 새 출처 없음):** 한투 코스피 종목 마스터(위 "국내 종목 마스터"의 `kospi_code.mst.zip`)에 코스피200 편입 표시와 시가총액이 들어 있다. 필드 위치는 공식 저장소 `stocks_info/kis_kospi_code_mst.py`의 `field_specs`와 `종목마스터정보(코스피).h`(2026-11-10 curl로 받아 대조)에서 확인했다. 뒷부분 고정 227자 기준:
  - 0~2 증권그룹(`ST`=주권). 18번째 글자(0부터) `kospi200_apnt_cls_code` = KOSPI200 섹터업종, `0`=해당없음, 그 외 편입. 코드: 1 건설, 2 중공업, 3 철강소재, 4 에너지화학, 5 정보통신, 6 금융, 7 필수소비재, 8 자유소비재, 9 산업재, A 건강관리, B 커뮤니케이션서비스(헤더 파일 주석 그대로).
  - 212~221(끝에서 다섯째 필드, 9자, 0 채움) `prdy_avls_scal` = 전일기준 시가총액(억원). 그 뒤에 그룹사코드 3자와 1자 플래그 3개가 온다.
  - 실제 파일(2026-11-10) 점검: `ST`이면서 섹터업종이 0이 아닌 종목이 201개, 시가총액 합 38,151,041억원. 첫 줄 `000080`은 섹터 7, 시가총액 `000011466`. `KOSPI100`·`KOSPI50` 열은 `Y`/`N`이라 쓰지 않는다.
  - 앱은 편입 종목의 시가총액 몫(%)을 비중으로 쓴다. 지수 공식 비중(유동비율 반영)과는 다르다. 화면 출처 문구에 그렇게 적는다. 상장 종목 갱신이 받는 파일과 같아서 주 1회와 앱 시작 때 자동으로 받고 시드가 없다.
- **나스닥100 히트맵용 보유 종목 파일(확인하지 못함):** Invesco QQQ 보유 종목 다운로드(`https://www.invesco.com/us/financial-products/etfs/holdings/main/holdings/0?audienceType=Investor&action=download&ticker=QQQ`)는 처음 `-L` 없이 406이었다. `Accept: */*`와 `text/csv`, 일반 UA로 다시 해 보니 301로 `https://www.invesco.com/us/en/financial-products/etfs.html`(HTML 페이지, 426KB)로 옮겨질 뿐 CSV는 오지 않는다. 문서화된 내려받기 주소를 찾지 못했다. 나스닥 공식 사이트의 구성 종목 파일은 문서로 확인된 주소가 없고 HTML은 긁지 않는다. 그래서 나스닥100 히트맵은 만들지 않고, 화면에서 탭을 막고 "구성 목록 출처 미확인"이라고 적는다. 기억에서 쓴 목록·비중은 싣지 않는다.
- 시드: `sp500.csv`만 있다. 위 SPY·업종 ETF 파일에서 만든 스냅샷(505줄, 2026-11-09 기준)이다.

### 히트맵 시세

- 토스 `GET /api/v1/prices?symbols=`(최대 200종목, 국내·미국 모두)로 현재가를 한 번에 받고, 전일 종가는 `GET /api/v1/candles?symbol=&interval=1d&count=5`로 구한다(전일 대비 값이 `prices`에 없기 때문이다). 전일 종가는 날짜가 바뀌기 전까지 다시 받지 않는다. 키가 없으면 호출하지 않는다.
- 호출 한도는 TossClient 안의 문 하나가 지킨다: 일봉(종목·지표 모두) 약 15/s, 시세(`prices`) 10/s. 429를 받으면 일봉(또는 시세) 호출을 요청 없이 1초, 2초, 4초 … 최대 2분 쉬고(WARN 로그, 비밀값 없음), 성공하면 처음으로 돌아간다. 실패·전일 종가 없음은 10분 동안 다시 부르지 않고, 받는 중인 종목은 건너뛴다.

- **나스닥100 구성 종목: 한투 해외 지수 마스터 (2026-11-23 내려받아 파싱해 확인).**
  - 주소 `https://new.real.download.dws.co.kr/common/master/frgn_code.mst.zip`. 공개 파일이고 키가 필요 없다. zip에는 `frgn_code.mst` 하나가 있고 매일 갱신된다(2026-11-23 05:58자).
  - cp949 텍스트이고 한 줄이 고정 104바이트, 13,021줄이다. 0번 바이트는 종류 코드(`Q` = 미국 주식), 1~10번 바이트(10바이트, 11번 바이트부터 영문명)는 종목 코드(공백으로 채움)이며 클래스 구분은 소문자 접미어다(`BRKb`).
  - 미국 주식 줄(`Q`)만 편입 표시를 읽는다. 다른 나라 줄은 이름이 길어 편입 표시 자리까지 글자가 차 있고, `Q` 줄 중 일부(대부분 AMEX)는 업종과 세 표시가 빈칸이다(2026-11-23: `Q` 744줄 중 빈칸 100줄). 빈칸은 편입 아님으로 본다. 실제 파일을 파서에 넣어 나스닥100 101개가 나오는 것을 확인했다(2026-11-23).
  - 줄 끝 14바이트는 종목업종코드(4), 다우30 편입(1), 나스닥100 편입(1), S&P500 편입(1), 거래소(4, `NASD`/`NYSE` 등), 국가구분(3)이다. 편입 표시는 0 또는 1이다. 줄 예: AAPL은 `CPR 111NASD501`, BRKb는 `FIS 001NYSE501`로 끝난다.
  - 열 이름은 공식 저장소 `koreainvestment/open-trading-api`의 `stocks_info/overseas_index_code.py`(종목업종코드, 다우30 편입종목여부, 나스닥100 편입종목여부, S&P 500 편입종목여부, 거래소코드, 국가구분코드)와 같다.
  - 2026-11-23 개수: 나스닥100 101(GOOG와 GOOGL 모두 포함), S&P500 500, 다우30 30.
  - 교차 확인: 한투 S&P500은 SPY 보유 종목(State Street)과 504 중 500개가 겹치고, 한투 나스닥100은 equibles.com의 QQQ 목록(N-PORT, 2026-06-30 기준)과 101 중 99개가 겹친다. 차이는 equibles 쪽이 5개월 묵은 것으로 설명된다.
  - 비중 열이 없다. 그래서 나스닥100 히트맵은 만들지 않고 구성 종목으로만 쓴다(매매 엔진의 진입 후보, ADR-0018 보강 5).
  - 구현: `KisOverseasIndexMaster`가 읽는다. 나스닥100 종목 수가 95~110이 아니거나 줄이 104바이트가 아니면 받은 파일을 버리고 마지막 정상 데이터를 두며 경고를 남긴다. `BRKb`는 `BRK.B`로 바꿔 SPY의 모양과 맞춘다. 줄바꿈 유무(CRLF, LF, 없음)는 확인한 파일로 구별하지 못해 세 경우를 모두 받는다. 시험은 시험 안에서 만든 바이트만 쓰고 내려받지 않는다.
