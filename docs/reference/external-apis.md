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

## 코스피200 야간선물

미확인. 토스 API에는 없다. 후보는 한국투자증권 Open API(사용자가 키 보유)지만 엔드포인트를 확인하지 못했다. 1단계에서는 "출처 미설정"으로 표시한다.

## 네이버 검색 API (뉴스)

- `GET https://openapi.naver.com/v1/search/news.json?query=&display=100&start=1&sort=date`
- 헤더: `X-Naver-Client-Id`, `X-Naver-Client-Secret`
- `display` 최대 100, `start` 최대 1000. 즉 검색어당 최신 1,100건 안쪽까지만 넘겨 볼 수 있다. 하루 호출 한도 25,000.
- 응답 `{lastBuildDate, total, start, display, items[] {title, originallink, link, description, pubDate}}`. `title`·`description`에 `<b>` 태그와 HTML 엔티티(`&quot;` 등)가 들어 있다. `pubDate`는 RFC 1123(예 `Mon, 26 Sep 2016 07:50:00 +0900`).

## DART Open API (국내 공시)

- `GET https://opendart.fss.or.kr/api/list.json?crtfc_key=&bgn_de=YYYYMMDD&end_de=YYYYMMDD&page_no=1&page_count=100`
- 응답 `{status, message, page_no, page_count, total_count, total_page, list[] {corp_cls, corp_name, corp_code, stock_code, report_nm, rcept_no, flr_nm, rcept_dt, rm}}`. `status` `"000"` 정상, `"013"` 조회된 데이터 없음, 그 밖은 오류.
- `corp_code` 없이 조회하면 기간이 최대 3개월이다. 전체 공시를 받아 `stock_code`가 수집 대상인 것만 남긴다.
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
- Jev: TypeSafe AI 호스팅, 얼리 액세스. baseUrl·키는 사용자가 넣는다(미확인).
- Kev: `python -m kev.serve`로 띄운다(Apple Silicon은 MLX, NVIDIA는 CUDA). 포트는 설정값.
- Laya: `pip install "laya[serve]"` 후 `laya-serve`. 기본 포트 8000(README 예시).

## Ollama

- `POST {baseUrl}/api/chat` 본문 `{"model": "...", "messages": [{"role":"system","content":...},{"role":"user","content":...}], "stream": false, "format": <JSON Schema 객체>}`
- 응답 `{"message": {"role":"assistant","content":"<format에 맞는 JSON 문자열>"}, ...}`
- 기본 주소 `http://localhost:11434`. 모델 이름은 설정값.

## 업비트 Open API (코인 시세, 키 없음)

출처: 2026-11-07 실제 호출로 확인.

- 현재가: `GET https://api.upbit.com/v1/ticker?markets=KRW-BTC,KRW-ETH` → 배열 `[{market, trade_price, prev_closing_price, signed_change_price, signed_change_rate, change("RISE"|"EVEN"|"FALL"), timestamp(ms), trade_date_kst, trade_time_kst, ...}]`. 숫자는 JSON 숫자. `signed_change_rate`는 소수비율.
- 분봉: `GET https://api.upbit.com/v1/candles/minutes/{unit}?market=KRW-BTC&count=200` (unit 1·3·5·10·15·30·60·240) → 최신 먼저 `[{candle_date_time_utc, candle_date_time_kst, opening_price, high_price, low_price, trade_price(종가), timestamp, ...}]`.
- 일봉: `GET https://api.upbit.com/v1/candles/days?market=KRW-BTC&count=30` → 같은 형태에 `prev_closing_price, change_price, change_rate`가 더 있다.
- 가격은 원화다. 공개 API 요청 한도가 있으니 짧게 캐시해서 쓴다.

## FRED 추가 시리즈 (글로벌 지표용)

- `VIXCLS`(VIX 종가), `DGS10`(미 10년물), `DGS2`(미 2년물). 응답 형식은 위 FRED 절과 같다. 값이 `"."`인 날은 건너뛴다. 일별 값이라 카드에 "일별"로 표시한다.
