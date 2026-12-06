# 용어집

코드, 화면, 문서에서 같은 말을 같은 이름으로 쓴다. "쓰지 않는 말"로 클래스나 변수 이름을 짓지 않는다.

| 용어 | 뜻 | 코드 이름 | 쓰지 않는 말 |
|---|---|---|---|
| 판정 | 기사 1건과 대상(종목이나 시장)에 대해 모델이 내놓은 호재/악재/중립 결과와 확률. 저장하면 고치지 않는다. 공시 판정(`DisclosureAssessment`)은 이것과 따로 agent 컨텍스트가 갖는 기록이다(ADR-0021) | `Judgment` | 분석, 예측, 시그널 |
| 호재 | 대상에 좋은 소식이라는 판정. 화면에서는 빨강 | `POSITIVE` | 긍정, 매수 신호 |
| 악재 | 대상에 나쁜 소식이라는 판정. 화면에서는 파랑 | `NEGATIVE` | 부정, 매도 신호 |
| 중립 | 어느 쪽도 아니라는 판정 | `NEUTRAL` | 보통, 무관 |
| 판단 보류 | 확률이 기준값보다 낮아 방향을 확정하지 않은 상태. 화면에 표시하고 매매에는 쓰지 않는다 | `withheld` | 불확실, 미정, 스킵 |
| 주 판정자 | 화면 기본 표시와 2단계 매매 입력에 쓰는 판정 모델. 확인 관문 전에는 Jev | `primaryModel` | 메인 모델, 대표 모델 |
| 판정 모델 | 호재/악재 판정을 내는 모델(Jev, Kev, Laya, 로컬 LLM). 모델 ID와 기준값을 가진다 | `DecisionModel` | 분류기, 판정기 |
| 늦은 판정 | 기사 발행 후 설정 시간(기본 6시간)이 지나서 한 판정. 적중률은 포함/제외 값을 둘 다 보여 주고, 매매에는 쓰지 않는다 | `late` | 지연 판정, 오래된 판정 |
| 소급 | 운영 시작 전 과거 기사를 거슬러 한 판정. 적중률 통계에서 항상 뺀다 | `backfill` | 과거 판정, 재판정 |
| 적중 | 호재 판정 뒤 초과수익이 0보다 크거나, 악재 판정 뒤 0보다 작은 경우. 중립은 초과수익이 작을 때. "정답"은 사람이 표시한 정답(정답 표시)만 뜻한다 | `hit` | 정답, 성공 |
| 거래소 | 종목이 상장된 곳: 코스피, 코스닥, 나스닥, NYSE, AMEX. 시장(국내/미국)보다 잘게 나누며, 표시와 벤치마크 선택에 쓴다 | `Exchange` | 증권거래소, 마켓 |
| 초과수익 | 종목 수익률에서 같은 시장 지수(국내 코스피, 코스닥 종목은 코스닥, 미국 나스닥)의 수익률을 뺀 값. 신호 채점의 초과수익은 지수가 아니라 같은 시장 채점 대상 종목을 똑같이 나눠 든 수익률을 뺀 값이라 이름에 기준을 붙인다. 공시 신호 채점(ADR-0034)은 같은 보유 기간 국내 구성 종목 전체를 똑같이 나눠 든 수익률을 뺀다 | `excess`(`excess1d`, `excess5d`), 신호 채점은 `excessOverMembersPct`, `meanExcessOverMembersPct` | 알파, 상대수익 |
| 기준일 | 적중 계산의 기준 가격을 잡는 거래일. 기사 발행 시각 이후 정규장이 끝나지 않은 첫 거래일 | `referenceDay` | 판정일, 평가일 |
| 차트 판정 | 계산한 차트 선과 숫자를 모델이 해석해 앞으로 5거래일의 방향(상승/하락/중립)과 확률을 낸 결과. AI 의견이며 저장하면 고치지 않고, 5거래일 뒤 초과수익으로 채점한다. 기사 판정과 따로 집계한다 | `ChartJudgment` | 차트 분석, 차트 예측, 기술적 분석 |
| 자동 선 | 고점·저점에서 코드가 계산한 지지·저항선과 추세선. 사실이며 AI 판단이 아니다 | `ChartLevels` | AI 선, 추천 선 |
| 직접 그은 선 | 사용자가 차트에 직접 그은 수평선과 추세선. 차트 판정 입력에도 들어간다 | `ChartDrawing` | 내 선(화면 표기만), 사용자 선, 메모 선 |
| 수집 대상 | 뉴스·공시를 모으는 종목이나 키워드. 보유, 관심, 코스피200·나스닥100 구성 종목 순으로 우선한다. 시장 전체 뉴스는 대상 없이 `MARKET_KEYWORD`(시장 전반) 우선순위로 들어온다 | `CollectionTarget` | 검색어, 구독 종목 |
| 상장 종목 | 코스피·코스닥·나스닥·NYSE·AMEX에 상장된 주식 전체(ETF·ETN·리츠·스팩 제외). 기사 제목에서 종목을 찾는 기준 목록. 외부 파일 형식인 한투 "종목 마스터"(`KospiStockMaster` 등)는 출처 이름이라 예외 | `ListedStock` | 전 종목, 유니버스, 마스터 |
| 지수 구성 종목 | 코스피200·나스닥100을 이루는 종목. 사용자가 채운 CSV(`index-members/`)에서 온다. 매매 엔진이 쓰는 구성 종목은 이것이 아니라 시장 컨텍스트가 받는 코스피200·S&P500·나스닥100 목록이고 계약 뷰 `trading_index_member_v`로만 읽는다(`IndexMember`, `IndexMembership`) | `IndexMembers`(수집 대상), `IndexMember`(매매) | 유니버스 |
| 매매 대상 | 엔진이 신규 진입을 할 수 있는 종목의 범위(`scope`). `INDEX_MEMBERS`(기본)는 지수 구성 종목 중 엔진이 직접 고르고, `WATCHLIST`는 관심 종목만이다. 보유 종목의 청산과 보호 주문은 범위와 상관없이 계속 관리한다 | `TradingScope` | 유니버스, 종목 풀, 워치 대상 |
| 진입 후보 | 한 순환에서 진입할 수 있는 종목. `INDEX_MEMBERS`에서는 진입 조건 판정이 있는 지수 구성 종목만 후보가 되고 확률이 높은 순으로 상한(기본 10)까지 고른다. `WATCHLIST`와 가격만 쓰는 백테스트에서는 후보가 관심 종목 목록이나 비중 순 구성 종목 그대로이고, 판정 조건도 후보 상한도 없다(백테스트는 시장마다 100개, 합계 200개까지, 판정을 쓸 때도 같다). 후보여도 이동평균 조건과 한도를 거쳐야 산다 | `EntryCandidate`, `CandidateSelectorService` | 추천 종목, 픽, 시그널 종목 |
| 발견 종목 | 기사 제목에서 찾아 붙인 종목 가운데 보유 종목, 관심 종목, 지수 구성 종목 어디에도 속하지 않는 종목. 기사가 아니라 종목마다 따진다: 한 기사에 보유 종목과 발견 종목이 함께 붙을 수 있다 | (전용 코드 이름 없음. 붙은 종목이 `HOLDING`·`WATCHLIST`·`INDEX_MEMBER` 어느 쪽에도 속하지 않는 경우) | 신규 종목, 추천 종목 |
| 수집 구간 누락 | 기계가 꺼져 있어서 수집하지 못한 시간 구간. 켜질 때 따라잡는다 | `CollectionGap` | 빈 구간, 유실 |
| 테마 | 설정 파일에 등록된 눈여겨볼 주제(AI 반도체, 2차전지 등). 기사를 이 목록에 분류한다 | `Theme` | 섹터, 카테고리 |
| 테마 후보 | 목록에 없어서 LLM이 제안만 한 새 테마. 사용자가 승인하면 테마가 된다 | `ThemeCandidate` | 신규 테마, 추천 테마 |
| 국제 정세 | 금리, 환율, 전쟁·분쟁, 무역·관세, 유가 등을 요약하고 국내장·미국장 영향 방향을 붙인 항목 | `GeopoliticsBriefing` | 매크로 요약, 시황 |
| 글로벌 지표 | 나스닥100 선물, SOX, VIX, 미 국채 금리, 달러 인덱스, 원/달러 환율, 금, 유가, 비트코인, 이더리움 | `GlobalIndicatorId`, `GlobalIndicatorSnapshot` | 해외 지표, 매크로 지표 |
| 지수 | 코스피, 나스닥, S&P500, 나스닥100 같은 시장 지수의 시세 | `IndexQuote` | 인덱스 가격 |
| 장 상태 | 시장이 지금 정규장인지, 장전·장후인지, 휴장인지 | `SessionStatus` | 마켓 상태, 개장 여부 |
| 매매 엔진 | 규칙을 평가해 주문을 내는 별도 프로그램. app과 DB로만 주고받는다. 2단계는 모의 모드로만 돈다 | `engine`(모듈), `EngineRunner` | 봇, 자동매매기, 트레이더 |
| 모의 주문 | 실제로 보내지 않고 토스 시세로 체결을 흉내 내 기록만 하는 주문. 실제보다 낙관적이다 | `Order`(`TradingMode.PAPER`), `PaperBroker` | 가상 주문, 테스트 주문, 시뮬레이션 |
| 한도 | 매매 엔진이 주문마다 강제하는 상한: 하루 손실, 종목당 투입 금액, 하루 주문 횟수, 최대 보유 종목 수 | `TradingLimits` | 제한, 리밋, 룰 |
| 비상 정지 | 매매 엔진을 멈추는 스위치. 두 단계다: 신규 매수 중지(`PAUSE_ENTRIES`, 진입 주문만 취소하고 청산·보호 주문은 계속)와 전체 정지(`HALT`, 보호 주문까지 모두 취소하고 아무것도 내지 않음). 정지 파일과 읽을 수 없는 상태는 전체 정지다. 자동으로 팔지 않는다 | `KillSwitch`, `KillLevel` | 킬스위치(화면 표기만), 긴급 청산, 전량 매도 |
| 보호 주문 | 진입마다 짝으로 거는 손절 주문. 증권사 쪽 조건주문으로 두는 것이 목표다. 모의 모드에서는 흉내만 낸다 | `OrderKind.PROTECTIVE` | 스톱, 안전장치 |
| 통과 기준 | 실거래를 켜기 전에 모두 만족해야 하는 조건(ADR-0016). 하나라도 못 넘으면 모의 모드에 머문다. 켜진 차트 진입 경로(돌파, 눌림목)는 경로마다 측정 통과(ADR-0033·0034)가 필수 항목이고, 측정과 이어지기 전에는 늘 미충족이다(ADR-0035) | `GoLiveGateService`(trading 도메인의 순수 판단), `EntryPaths`, `GoLiveGateService.ENTRY_MEASUREMENT_PREFIX` | 졸업 기준, 승인 조건 |
| 확정 대기 | 환율을 전혀 몰라서 원화 금액을 확정하지 못한 체결. 체결은 현지 통화로 기록하고 원화 장부·거래 기록만 미뤄 두며, 신선한 환율이 오면 한 번만 확정한다. 확정하지 못한 손실이 있는 동안 신규 매수는 막힌다 | `PendingFxSettlement`, `UnsettledFx`, `FxSettler` | 환율 보류, 미정산 |
| 지표 이력 | 글로벌 지표와 야간선물 값을 시각과 함께 쌓은 기록. 매매 규칙이 그 시점의 값을 쓰게 한다 | `IndicatorObservation` | 지표 로그, 시세 히스토리 |
| 매매 가능 판정 | 판단 보류, 늦은 판정, 소급이 아니고 기준 가격 시각보다 먼저 끝난 판정. 매매 입력과 통과 기준의 표본이 된다 | `actionable` | 유효 판정, 사용 가능 판정 |
| 정답 표시 | 사람이 기사와 대상(종목이나 시장)마다 정한 호재/악재/중립. 사람이 정한 사실이며 AI 판정이 아니다. (기사, 대상)마다 현재 값 하나이고 고칠 수 있다 | `ArticleLabel`, `LabelValue` | 라벨링, 태깅, 정답지 |
| 모델 확인 관문 | 정답 표시를 모아 판정 모델을 재고 주 판정자를 정하는 일. 시장마다 목표 건수(기본 100)를 채우면 "done". 통과 기준(ADR-0016)의 첫째 조건 | `ModelCheckGateQuery`, `ModelCheckUseCase` | 모델 평가, 벤치마크 |
| 돌파 매수 | 진입 경로 B. 그 시장의 마지막 완결된 일봉에서 종가가 저항선(2번 이상 닿음)을 ATR의 0.2배 넘게 넘었거나 내려오는 추세선이 막 깨졌고, 거래량이 20봉 평균의 1.5배 이상이며 종가가 20일 이동평균 위일 때 산다. 가격만 보므로 백테스트할 수 있다. 시장마다 장이 끝난 뒤 하루 한 번(시장마다 비중 순 최대 100개) 훑는다. 판정 경로(`entry.judgment_sma`)와 후보 상한, 한도, 주문 게이트를 함께 쓴다 | `entry.breakout`, `BreakoutRule`, `BreakoutDetectorService`, `BreakoutHit` | 브레이크아웃(화면 표기만), 돌파 신호 매매, 추세 추종 |
| 지지선 손절 | 새로 연 보유 종목의 초기 손절. 진입가 아래 가장 가까운 지지선에서 ATR의 0.5배를 뺀 가격이고 진입가의 -2%~-8% 안이다. 지지선이 없으면 -5%. 보호 주문 가격이 되고 목표는 다음 저항선(없으면 +10%)이다. 돌파 경로(`breakout.exitPolicy: LEVEL`)로 연 종목만 따른다(백테스트 전용인 반등 경로도 이 정책이다). 판정 경로로 연 종목과 이 변경 전에 연 종목은 고정 손절·익절(`FIXED`, -5%/+10%)이고, 정책은 보유 종목이 열릴 때 저장한다(`entry.exitPolicy`, `breakout.exitPolicy`) | `exit.level_stop`, `protective.level_stop`, `ExitPolicy.LEVEL`, `LevelExitRules`, `LevelPlannerService` | 동적 손절, 스톱 라인, ATR 손절 |
| 추적 손절 | 종가가 진입가 + ATR의 1배 이상이 되면 시작해, 손절을 진입 이후 최고 종가 - ATR의 2배로 올리는 일. 손절은 내려가지 않고, 올릴 때 새 보호 주문을 먼저 내고 옛 주문을 나중에 취소한다 | `exit.trailing_stop`, `protective.trailing_stop`, `TrailingStopService`, `Position.trailing` | 트레일링 스톱(화면 표기만), 이익 보호선 |
| 손익비 | (다음 저항선 - 진입가) / (진입가 - 손절). 돌파 매수는 1.5 이상일 때만 산다. 위에 저항선이 없으면 통과한다 | `rewardRisk`, `minRewardRisk`, `LevelPlan` | 리스크 리워드, R배수 |
| 에이전트 | 로컬 LLM 하나에 역할마다 다른 프롬프트를 준 팀의 구성원(ADR-0021). 팀은 뉴스 판정, 사건 묶기, 공시 판정, 시장 분위기, 매매 의견의 다섯 역할이다(화면에 보이는 목록이고 코드 enum이 아니다). 뉴스 판정은 judgment의 판정, 사건 묶기는 news의 결정적 코드이고, agent 컨텍스트가 갖는 메시지 종류는 나머지 셋과 협의의 검토 에이전트(ADR-0022)다. 주문을 정하지 않는다 | `AgentKind`(`DISCLOSURE`, `MARKET_MOOD`, `TRADE_OPINION`, `OPINION_REVIEW`, `agent_message.agent`의 CHECK와 같다) | 봇, AI 비서, 트레이더, 뉴스 분석·공시 분석(판정이라 부른다) |
| 에이전트 메시지 | 에이전트 하나가 낸 고정 필드 출력 한 건. 보낸 에이전트, 모델 ID, 프롬프트 버전, 입력(기사·판정·묶음·메시지·지표의 ID), 출력, 시각을 갖는다. 넣기만 하고 고치지 않는다. 뉴스 판정은 메시지 표에 사본을 만들지 않고 판정 행을 ID로 가리킨다 | `AgentMessage`(`agent_message`) | 채팅, 대화, 로그, 신호 |
| 입력 링크 | 에이전트 메시지가 무엇을 보고 나왔는지를 ID로 남긴 줄. 흐름 화면이 주문에서 기사까지 거슬러 올라가는 길이다 | `AgentMessageInput`(`agent_message_input`), `input_kind` | 출처, 참조 로그 |
| 근거 | 에이전트가 쓴 짧은 자유 글(`reasons`). 화면에만 보이고 다른 에이전트의 프롬프트에는 절대 넣지 않는다(프롬프트 주입 방어) | `reasons` | 설명, 분석 내용 |
| 사건 묶음 | 같은 대상(종목이나 시장 전체)의 같은 사건을 다룬 기사들. 뉴스는 제목 임베딩의 코사인 유사도와 시간 창으로, 공시는 정해진 키로 코드가 정한다(`cluster-v2`, ADR-0030·0031). 뉴스는 뉴스끼리, 공시는 공시끼리만 묶는다. 2026-12-01 전의 묶음은 제목 글자 유사도로 묶은 `cluster-v1`이고 지금은 새로 만들지 않는다 | `EventCluster`, `EventClusterMember`, `EmbeddingClusterPolicyService`, `TitleNormalizerService`(정규화), `DisclosureKeyService`(공시 키), `ClusterArticlesPolicyService`(대상·열린 기간·공시 배정) | 토픽, 이슈, 클러스터(화면 표기만), 중복 묶음 |
| 임베딩 | 정규화한 기사 제목을 임베딩 모델(`bge-m3`, 1024차원)이 바꾼 숫자 벡터. `cluster-v2`가 같은 사건을 찾는 재료이고 `news_embedding` 표에 (기사, 대상)마다 하나 둔다. 판정이 아니며 AI 판단으로 화면에 보이지 않는다. 모델을 바꾸면 벡터끼리 비교할 수 없으므로 `algorithm_version`도 바꾼다 | `TitleEmbeddingStore`, `TitleEmbeddingEntry`, `OllamaEmbedding`, `news_embedding` | 벡터화, 의미 분석, 문장 이해, 임베딩 판정 |
| 반복 기사 | 이미 있는 사건 묶음에 든 (기사, 대상). 판정은 하고 채점도 하지만 매매 의견을 부르지 않는다. 묶음을 연 첫 기사는 새 기사(`NEW`)다. "중복"은 수집 때 걸러내는 것만 뜻한다: 외부 키가 같은 기사는 버리고, 다른 출처에서 온 같은 기사는 하나로 합친다(ADR-0025) | `ClusterRole.REPEAT`(`NEW`의 반대) | 중복 기사, 재탕 기사 |
| 같은 기사의 다른 출처 | 다른 출처(또는 같은 출처의 다른 키)에서 온 같은 기사를 한 줄로 합칠 때, 대표가 아닌 사본의 외부 키·출처·링크를 기사 줄에 딸려 기억한 것. 같은 기사는 뉴스끼리, 시장·정규화한 제목·발행 시각(초)이 모두 같을 때뿐이다. 다음 수집에서 그 키는 이미 있는 것으로 보고, 기사 줄은 바꾸지 않는다(ADR-0025) | `ArticleAlias`(`article_alias`), `SameArticleService` | 별칭, 중복 기사, 미러 |
| 공시 판정 | DART·EDGAR 공시 1건과 종목에 대해 로컬 LLM이 낸 영향(호재/악재/중립), 확률, 종류, 중요도. 기사 판정과 따로 저장하고 채점한다 | `DisclosureAssessment`(`agent = DISCLOSURE`, `disclosure-v1`) | 공시 분석, 공시 요약, `DisclosureJudgment`(판정과 헷갈림) |
| 시장 분위기 | 시장마다 매매일 하루 한 번 내는 위험 선호(`risk_on`), 중립, 위험 회피(`risk_off`)와 확률. 분위기 점수(규칙)와 시장 전체 뉴스에 대한 LLM 해석을 정한 공식으로 합친다. 지표가 모자라면 `unknown`이다. 그 매매일의 지수 방향으로 채점한다 | `MarketMoodService`, `MoodState`(`agent = MARKET_MOOD`, `mood-v1`) | 센티먼트, 시황, 장세 판단, 공포 지수 |
| 분위기 점수 | 나스닥, 코스피200 야간선물, VIX, 원/달러 이력으로 코드가 계산한 -1~1의 숫자(`mood-score-v1`). AI 판단이 아니다 | `MoodScoreService`, `numericScore` | 지표 점수, 리스크 지수 |
| 분위기 관문 | 규칙이 시장 분위기로 신규 매수를 막거나(위험 회피, `unknown`, 없음) 크기를 줄이는(중립 0.5배) 일. 늘리지는 않고 청산과 보호 주문은 보지 않는다. 고른 진입 경로에만 건다 | `moodGate`, `MoodGatePolicyService`, 사유 `mood_risk_off`·`mood_unavailable` | 분위기 필터, 리스크 필터, 시장 필터 |
| 매매 의견 | 종목 하나에 대해 로컬 LLM이 정해진 필드(판정, 사건 묶음, 차트 선, 분위기, 보유 여부)만 보고 낸 매수/매도/보유 의견과 확률. 새 사건 묶음이 부를 때만 나온다. AI 의견이며 주문이 아니고, 5거래일 초과수익으로 채점한다 | `TradeOpinion`, `OpinionAction`(`BUY`, `SELL`, `HOLD`, `opinion-v1`) | 추천, 매수 신호, 시그널, 콜, 매매 판정 |
| 의견 경로 | 진입 경로 C. 고정한 모델·프롬프트 버전의 매수 의견(확률 0.8 이상, 30분 안)이 있는 종목 가운데 마지막 종가가 20일 이동평균 위인 것을 산다. 판정 경로·돌파 경로와 후보 상한, 한도, 주문 게이트를 함께 쓰고 상한을 맨 뒤에 채운다 | `entry.opinion`, `OpinionRule` | AI 매매, 의견 매매, 자동 추천 매수 |
| 의견 매도 청산 | 보유 종목에 고정한 모델·프롬프트 버전의 매도 의견(확률 0.8 이상, 판단 보류·늦음 아님, 보유 시작 뒤, 30분 안)이 오면 모의 청산하는 규칙(ADR-0032). 손절과 악재 판정 청산보다 뒤, 익절보다 앞이다. 진입 경로와 청산 정책에 상관없이 모든 보유 종목에 쓴다 | `exit.opinion_sell`, `ExitRules.opinionSellMinProbability` | AI 매도, 매도 신호, 손절(손절은 가격 규칙이다) |
| 차트 거름망 | 판정 경로(A)의 후보가 호재·확률·이동평균 조건을 채운 뒤 자동 선으로 더 보는 두 조건(ADR-0024). 지금 가격 위 가장 가까운 저항선까지 ATR의 1배 이상 남아야 하고, 깨지지 않은 내려오는 추세선 아래면 사지 않는다. 일봉이 없으면 사지 않는다. 사는 것을 줄이기만 하고 청산·수량·한도는 그대로다. 돌파 경로와 의견 경로에는 걸지 않는다. 코드 기본값은 꺼짐이다 | `entry.chartFilter`, `ChartFilterRule`, `ChartFilterService`, 사유 `no_room_to_resistance`·`below_falling_trendline`·`chart_unavailable` | 차트 필터, 기술적 필터, 차트 판정(AI가 차트를 해석한 것과 헷갈림) |
| 반등 경로 | 크게 내린 뒤 돌아선 자리를 가격만으로 잡는 진입 경로(ADR-0024). 최근 60봉의 최고 종가에서 최저 종가까지 ATR의 4배 이상 내렸고, 그 뒤 확정된 스윙 저점에서 ATR의 1배 이상 되올라 5일 이동평균 위이며, 하락 폭의 절반을 아직 되돌리지 않았을 때다. 청산은 지지선 청산이고 손절은 그 저점 아래다. **백테스트 전용**이다: 운영 엔진은 이 경로로 주문을 내지 않고, 규칙 파일에서 켜면 엔진이 시작하지 않는다 | `entry.rebound`, `ReboundRule`, `ReboundDetectorService`, `ReboundHit`, `ReboundScanner` | 저가 매수, 바닥 잡기, 낙폭 과대 매매, 역추세 |
| 눌림목 경로 | 오르는 종목이 잠깐 쉬었다 다시 가는 자리를 가격만으로 잡는 진입 경로(ADR-0033, 설계 3.1). 종가가 60일 이동평균 위이고 20일 이동평균이 60일 이동평균 위이며, 최근 20봉의 최고 종가에서 ATR의 2배 이상 눌렸고 최근 5봉 안에 저가가 20일 이동평균 + ATR의 0.5배 아래로 닿았으며, 마지막 종가가 전날 고가와 5일 이동평균 위이고, 눌린 동안의 최저 종가가 60일 이동평균 아래로 내려가지 않았을 때다. 청산은 지지선 청산이고 손절은 눌린 동안의 최저가 아래, 목표는 다음 저항선이다(손익비 1.5 이상). 측정(ADR-0033)은 넘지 못했고, ADR-0035 2단계부터 모의 엔진에서 켠다. 돌파 다음 순서다 | `entry.pullback`, `PullbackRule`, `PullbackDetectorService`, `PullbackHit`, `PullbackScanner` | 눌림 매수, 조정 매수, 풀백 |
| 시장 추세 관문 | 그 시장 지수의 마지막 완결 종가가 60일 이동평균 위일 때만 신규 매수하는 규칙(ADR-0033, 설계 4절). 국내는 토스 지표 일봉 `KOSPI`, 미국은 `SPY` 일봉이다. 지수 일봉이 없으면 사지 않는다. 청산과 보호 주문은 보지 않는다. 측정은 켠 것과 끈 것을 같이 낸다. ADR-0035 2단계부터 모의 엔진에서 켠다 | `marketTrendGate`, `MarketTrendGate`, `MarketTrendGateService`, `MarketTrendDecision`, 사유 `market_trend_down`·`market_trend_unknown` | 지수 필터, 레짐 필터, 시장 필터 |
| 뉴스 관문 | 그 종목에 24시간 안의 주 판정자 악재 판정(확률 0.8 이상, 판단 보류·늦음·소급 아님)이나 고정한 모델·프롬프트의 매도 의견(0.8 이상, 판단 보류·늦음 아님)이 있으면 신규 매수만 막는 규칙(ADR-0035 3단계). 판정·의견을 읽지 못하면 사지 않는다. 청산과 보호 주문은 보지 않는다. 막힌 후보는 시장·종목·완결일마다 하나씩 `trading_news_gate_block`에 남겨 통과한 후보와 수익을 견주고, 그 완결일 동안은 계속 막는다. 되돌려 잴 수 없어 백테스트에는 걸지 않는다 | `entryNewsGate`, `EntryNewsGate`, `RuleEvaluatorService.newsGate`, `NewsGateDecision`, `NewsGateBlock`, `trading_news_gate_block`, 사유 `news_negative`·`opinion_sell`·`news_gate_unknown` | 뉴스 필터, 악재 필터, AI 필터 |
| 차트 신호 | 일봉 가격만으로 낸 진입 후보(돌파, 눌림목, 반등. 같은 날 겹치면 이 순서로 산다). 그 시장의 마지막 완결 일봉으로만 낸다. AI 판단이 아니고 주문도 아니다. 판정 경로·의견 경로와 달리 과거로 되돌려 잴 수 있다(ADR-0033) | `ChartSignal`, `ChartSignalKind`, `ChartSignalDetector` | 시그널, 매수 신호, 차트 판정(AI가 차트를 해석한 것과 헷갈림) |
| 신호 채점 | 차트 신호(돌파, 눌림목, 반등) 하나하나를 한도·보유 수와 상관없이 계획대로 끝까지 따라가 재는 것(ADR-0033). 신호 봉 다음 거래일 시가에 사고 지지선 청산 계획대로 시가·종가에서만 판다(일중 고저는 보지 않는다). 왕복 비용을 빼고, 같은 기간 같은 시장의 채점 대상 종목을 똑같이 나눠 든 수익률을 뺀 값으로 채점한다(지수가 아니라 이 평균을 뺀다는 점이 판정의 초과수익과 다르다). 같은 날 신호는 날짜별로 먼저 평균한다. 종목마다 겹치지 않게 센다: 같은 종류·같은 종목의 앞 채점용 거래가 청산되는 날까지 난 신호는 채점하지 않고 겹친 것(`SignalOutcome.Overlapping`)으로 센다. 통과 기준은 채점된 신호 300건 이상, 평균·95% 신뢰구간 하한·기간 앞뒤 절반 평균이 모두 0보다 큼이다 | `ScoreChartSignalsUseCase`, `SignalScoringRunner`, `SignalOutcomeService`, `SignalOutcome`, `ScoredSignal`, `SignalScoreSummary`, `MeasurementQuery` | 시그널 백테스트, 신호 평가, 적중률(판정에만 쓴다) |
| 공시 신호 | 국내 DART 공시를 보고서 이름(`report_nm`)만으로 나눈 공시 종류: 자사주 취득·소각(`SHAREHOLDER_RETURN`), 공급계약(`SUPPLY_CONTRACT`), 희석(`DILUTION`)(ADR-0034). 이름은 NFKC와 공백 제거만 한 뒤 정해진 목록과 똑같아야 하고, `[기재정정]` 같은 말머리가 붙은 정정·첨부 공시, 종속회사 희석 공시, 결과 보고는 신호가 아니다. LLM을 쓰지 않아 같은 이름이면 같은 결과이고, 과거로 되돌려 잴 수 있다. AI 판단도 주문도 아니다. 나뉜 공시만 이름 목록 버전(`kind_rule_version`)과 함께 `trading_disclosure_signal`에 남기고, 1단계는 가격을 보지 않고 종류별 건수만 센다. 2단계 채점은 저장된 지금 버전의 공시를 접수일 뒤 시장의 첫 거래일 시가에 사서(그날 그 종목 봉이 없으면 사지 않고 센다) -5% 손절(시가·종가)이나 진입일을 첫날로 20번째 거래일 종가에 팔고, 종류마다 미리 정한 기준으로 진입 후보(`ENTRY`)와 관문 후보(`GATE`)를 잰다 | `DisclosureSignalKind`, `DisclosureSignalKindService`, `ClassifiedDisclosure`, `ClassifiedDisclosureStore`, `DisclosureCountRunner`, `CountDisclosureSignalsUseCase`, 2단계 `DisclosureSignal`, `DisclosureOutcome`, `DisclosureExit`, `ScoredDisclosure`, `DisclosureOutcomeService`, `DisclosureScoreSummary`, `DisclosureScoreCriteria`, `DisclosureSignalUse`(`ENTRY`, `GATE`), `DisclosureScoringRunner`, `ScoreDisclosureSignalsUseCase` | 공시 판정(LLM의 `DisclosureAssessment`와 헷갈림), 시그널, 매수 신호, 공시 분석, 공시 분류기, 공시 이벤트(사건 묶음과 헷갈림) |
| 시작일을 옮기는 백테스트 | 가격만 쓴 백테스트를 120일 창으로 5거래일씩 옮겨 가며 엔진과 같은 코드(한도 포함)로 여러 번 돌려 분포로 보는 것(ADR-0033). 일봉은 한 번 받아 모든 창이 같이 쓴다. 창이 겹치므로 통계 검정이 아니다. 통과 기준은 순손익 중앙값 > 0, 창의 2/3 이상에서 순손익 > 0, 최대 낙폭 중앙값이 하루 손실 한도의 5배 안이다 | `RollingBacktestUseCase`, `RollingBacktestRunner`, `RollingBacktestSummary`, `RollingWindow` | 롤링 백테스트(화면 표기만), 워크포워드, 몬테카를로 |
| 종목별 쉬는 시간 | 같은 종목의 매매 의견 사이에 두는 최소 간격(기본 2시간). 그동안 들어온 새 사건 묶음은 다음 의견 하나에 모은다 | `symbolCooldown` | 쿨다운(화면 표기만), 대기 시간 |
| 버린 출력 | 스키마 검증에 실패했거나 응답이 없어서 메시지로 만들지 않은 에이전트 호출. 이유와 함께 90일 남긴다 | `AgentRejection`(`agent_rejection`) | 오류 로그, 실패 메시지 |
| 협의 | 사건 묶음 하나가 부른 매매 의견을 정해진 단계(초안 → 검토 → 되묻기 → 최종)로 만드는 일(ADR-0022). 왕복은 한 바퀴뿐이고 단계마다 에이전트 메시지를 남긴다. 엔진은 최종 의견만 읽는다 | `DeliberationContext`, `deliberation_id`, `DeliberationStep`(`DRAFT`, `REVIEW`, `FINAL`) | 대화, 토론, 채팅 |
| 검토 에이전트 | 협의에서 초안 의견의 필드만 보고 반박 코드, 되묻기 요청, 확률 조정 제안을 내는 에이전트. 사라고 말할 칸이 없다 | `OPINION_REVIEW`, `review-v1` | 감시자, 심판, 악마의 변호인 |
| 반박 코드 | 검토 에이전트가 고르는 정해진 반박 종류(분위기가 반대, 같은 사건 반복, 근거 부족 등). 자유 글이 아니라 enum이다 | `ReviewChallenge` | 피드백, 코멘트 |
| 되묻기 | 검토 에이전트가 요청하고 코드가 실행하는 추가 사실 가져오기(공시 판정, 60일 차트, 같은 지수 종목 움직임). 협의당 한 번, 정해진 목록 안에서만 | `FollowUpRequest` | 질의, 툴 호출 |
