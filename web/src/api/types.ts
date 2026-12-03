// Task 12 화면용 API의 JSON 모양을 그대로 옮겼다(app/.../support/web/ApiModels.kt).
// 시각은 ISO-8601 UTC 문자열, BigDecimal은 JSON 숫자, 비율은 소수(-0.0112 = -1.12%), 빈 값은 null.

export type Verdict = "POSITIVE" | "NEGATIVE" | "NEUTRAL";
export type Impact = Verdict;
export type SourceType = "NAVER_NEWS" | "DART" | "EDGAR" | "KIS_NEWS_KR" | "KIS_NEWS_US" | "YONHAP_RSS";
export type SessionStatus = "PRE_OPEN" | "OPEN" | "DAY_MARKET" | "CLOSED" | "HOLIDAY";
export type MarketCode = "KR" | "US";
type IndexId = "NASDAQ_COMPOSITE" | "SP500" | "NASDAQ100" | "KOSPI200_NIGHT_FUTURES" | "KOSPI";
export type CandleInterval = "1d" | "1m";
export type Horizon = 1 | 5;

export interface IndexQuote {
  id: IndexId;
  label: string;
  value: number | null;
  change: number | null;
  changeRate: number | null;
  status: SessionStatus | null;
  statusLabel: string | null;
  source: string;
  configured: boolean;
  asOf: string | null;
}

interface UsImpact {
  nasdaqChangeRate: number | null;
  nightFuturesChangeRate: number | null;
  /** 사실만 적은 한 줄. 예: "나스닥 -1.12% (11월 6일 종가), 야간선물 출처 미설정". 값이 없으면 "출처 미설정", "데이터 없음". */
  text: string;
}

export interface NewsSymbol {
  symbol: string;
  name: string;
}

export interface Judgment {
  modelId: string;
  verdict: Verdict;
  /** "호재" | "악재" | "중립" | "판단 보류". withheld이면 "판단 보류"(verdict는 모델이 낸 그대로). */
  label: string;
  probability: number;
  withheld: boolean;
  /** 한 줄 근거. 신뢰할 수 없는 LLM 출력이므로 평문으로만 보인다. */
  reason: string | null;
  late: boolean;
}

/** 같은 기사를 준 출처 하나(ADR-0025). sourceType은 SourceType 이름이지만 서버가 문자열로 준다. */
export interface ArticleSource {
  sourceType: string;
  publisher: string | null;
  /** 비어 있을 수 있다(한투 뉴스는 링크를 주지 않는다). */
  url: string;
}

export interface NewsItem {
  articleId: string;
  /** 신뢰할 수 없는 외부 입력. 평문으로만 보인다. */
  title: string;
  url: string;
  publisher: string | null;
  sourceType: SourceType;
  publishedAt: string;
  symbols: NewsSymbol[];
  owned: boolean;
  /** 주 판정자의 판정. 아직 없으면 null("판정 대기"). */
  judgment: Judgment | null;
  otherJudgments: Judgment[];
  /**
   * 이 기사를 준 출처들. 첫 항목은 기사 줄 자신(대표), 그 뒤는 같은 기사의 다른 출처(수집 순).
   * 서버가 주지 않으면 undefined이고 기사 줄의 출처만 보인다.
   */
  sources?: ArticleSource[];
}

export interface ThemeRow {
  themeId: string;
  name: string;
  articles7d: number;
  growth: number | null;
  positiveRatio: number | null;
  symbols: NewsSymbol[];
}

export interface Briefing {
  category: string;
  categoryLabel: string;
  /** LLM이 쓴 요약. 평문으로만 보인다. */
  summary: string;
  krImpact: Impact;
  usImpact: Impact;
  sourceArticleIds: string[];
  generatedAt: string;
  modelId: string;
}

export interface SourceStatus {
  name: string;
  configured: boolean;
  lastSuccessAt: string | null;
  lastError: string | null;
}

export interface Overview {
  asOf: string;
  /** 항상 5개, 지수판 순서(NASDAQ_COMPOSITE, SP500, NASDAQ100, KOSPI200_NIGHT_FUTURES, KOSPI). */
  indices: IndexQuote[];
  usImpact: UsImpact;
  /** 최근 10건. */
  news: NewsItem[];
  /** 상위 5개. */
  themes: ThemeRow[];
  briefings: Briefing[];
  sources: SourceStatus[];
}

export interface NewsQuery {
  verdict?: "POSITIVE" | "NEGATIVE" | "WITHHELD";
  market?: MarketCode;
  owned?: boolean;
  page?: number;
  size?: number;
}

export interface Candle {
  time: string;
  open: number;
  high: number;
  low: number;
  close: number;
  volume: number;
}

export interface CandleJudgment {
  articleId: string;
  title: string;
  modelId: string;
  verdict: Verdict;
  label: string;
  probability: number;
  withheld: boolean;
  late: boolean;
  publishedAt: string;
  judgedAt: string;
}

export interface Candles {
  candles: Candle[];
  /** 모든 판정 모델의 판정. 첫 봉의 시각 이후에 발행된 이 종목 기사 것이다(최신부터 상한까지). `before`로 받은 쪽은 비어 있다. */
  judgments: CandleJudgment[];
  /** 주 판정자의 모델 ID. 차트 표시는 기본으로 이 모델의 판정을 쓴다. 옛 서버나 `before`로 받은 쪽에는 없다. */
  primaryModelId?: string | null;
  /** 이 시각 이후에 발행된 기사의 판정은 빠짐없이 judgments에 들어 있다. 기사 상한에 걸리면 첫 봉보다 늦다. 옛 서버나 `before`로 받은 쪽에는 없다. */
  judgmentsFrom?: string | null;
  /** 종목명. 계좌·종목 마스터·토스 어디에도 없으면 null. `before`로 받은 쪽에는 없다. */
  name?: string | null;
  /** 더 이전 봉을 받을 때 `before`로 넘기는 시각. null이면 더 이전 봉이 없다. */
  nextBefore?: string | null;
  /** 거래소(KOSPI, KOSDAQ, NASDAQ, NYSE, AMEX). 모르면 null. `before`로 받은 쪽에는 없다. */
  exchange?: string | null;
  /** 받은 봉으로 서버가 계산한 지지·저항선과 추세선(계산값, AI 판단 아님). `before`로 받은 쪽에는 없다. */
  levels?: ChartLevels | null;
}

export interface PriceLevel {
  kind: "SUPPORT" | "RESISTANCE";
  price: number;
  touches: number;
  firstTouch: string;
  lastTouch: string;
}

export interface ChartPoint {
  time: string;
  price: number;
}

export interface TrendLine {
  direction: "RISING" | "FALLING";
  from: ChartPoint;
  to: ChartPoint;
  /** 선을 마지막 봉 자리까지 늘린 끝점. */
  last: ChartPoint;
  slope: number;
  /** 마지막 종가가 선을 벗어났는지. */
  broken: boolean;
}

export interface ChartLevels {
  levels: PriceLevel[];
  trendLines: TrendLine[];
  summary: {
    lastClose: number;
    supportDistancePct: number | null;
    resistanceDistancePct: number | null;
    atr: number | null;
    volumeRatio: number | null;
  } | null;
}

export type DrawingKind = "HORIZONTAL" | "TREND";
export type DrawingPoint = ChartPoint;

/** 사용자가 직접 그은 선. 수평선은 price, 추세선은 from·to. */
export interface Drawing {
  id: string;
  kind: DrawingKind;
  interval: CandleInterval;
  price: number | null;
  from: DrawingPoint | null;
  to: DrawingPoint | null;
  createdAt: string;
}

export interface DrawingInput {
  kind: DrawingKind;
  price?: number;
  from?: DrawingPoint;
  to?: DrawingPoint;
}

export interface TossCredentialStatus {
  configured: boolean;
  source: "DB" | "ENV" | "NONE" | "DB_UNREADABLE";
  /** client_id의 끝 4자리. 비밀은 어디에도 내려오지 않는다. */
  clientIdHint: string | null;
  updatedAt: string | null;
}

export interface ThemeCandidate {
  name: string;
  firstSeenAt: string;
  articleCount: number;
  status: string;
}

export interface ThemeCandidateApproval {
  name: string;
  status: "APPROVED";
}

export interface AccuracyRow {
  key: string;
  judged: number;
  hits: number;
  hitRate: number | null;
}

export interface Accuracy {
  horizon: Horizon;
  includeLate: boolean;
  byModel: AccuracyRow[];
  byProbabilityBucket: AccuracyRow[];
  byMarket: AccuracyRow[];
  /** 모델별 통계를 판정이 기준 가격 시각보다 먼저 끝난 것으로 좁힌 값. */
  actionableByModel: AccuracyRow[];
  /** 차트 판정의 5거래일 적중률. 기사 판정 통계와 섞지 않는다. */
  chartJudgment: ChartAccuracyRow[];
}

export interface ChartAccuracyRow extends AccuracyRow {
  /** 평가가 끝난 판단 보류 수. judged와 hitRate에는 들어가지 않는다. */
  withheld: number;
}

export type ChartDirection = "UP" | "DOWN" | "NEUTRAL";

/** 차트 판정(AI 의견). 계산한 선은 사실이고 이 값은 모델의 해석이다. */
export interface ChartJudgment {
  id: string;
  symbol: string;
  exchange: string | null;
  asOfBar: string;
  modelId: string;
  promptVersion: string;
  direction: ChartDirection;
  directionLabel: string;
  probability: number;
  withheld: boolean;
  reasons: string[];
  keyLevel: number | null;
  judgedAt: string;
}

export interface ChartJudgments {
  /** 모델이 설정돼 있는지. false면 요청 단추를 막는다. */
  enabled: boolean;
  modelId: string | null;
  judgments: ChartJudgment[];
}

export interface ChartJudgmentCreated {
  /** false면 같은 기준 봉을 이미 판정한 기록을 그대로 돌려준 것. */
  created: boolean;
  judgment: ChartJudgment;
}

/** 종목명·코드 검색 결과 한 줄. 상장 종목(코스피·나스닥 주식)만. */
export interface StockSearchItem {
  symbol: string;
  market: MarketCode;
  name: string;
  /** KOSPI, KOSDAQ, NASDAQ, NYSE, AMEX. 거래소를 모르면 null. */
  exchange: string | null;
}

export interface WatchlistItem {
  symbol: string;
  market: MarketCode;
  name: string;
  addedAt: string;
}

export interface WatchlistRequest {
  symbol: string;
  market: MarketCode;
  name: string;
}

interface CollectionGap {
  source: string;
  query: string | null;
  from: string;
  to: string;
  reason: string;
}

interface ModelUsage {
  modelId: string;
  enabled: boolean;
  callsThisMonth: number;
  limit: number | null;
}

export interface Status {
  sources: SourceStatus[];
  gaps: CollectionGap[];
  models: ModelUsage[];
}

export interface ApiErrorBody {
  error: string;
}

// ---- 글로벌 지표 (GET /api/global-indicators, app/.../support/web/ApiModels.kt의 GlobalIndicatorsDto) ----

export type IndicatorGroupId = "US_RISK" | "RATES_FX" | "KR_INDEX" | "COMMODITY_CRYPTO";
export type GlobalIndicatorId =
  | "NASDAQ100"
  | "SEMICONDUCTOR"
  | "VIX"
  | "US_10Y"
  | "US_2Y"
  | "KR_BOND_3Y"
  | "KR_BOND_10Y"
  | "DOLLAR"
  | "USD_KRW"
  | "KOSPI"
  | "KOSDAQ"
  | "KOREA_ETF"
  | "GOLD"
  | "OIL"
  | "BITCOIN"
  | "ETHEREUM";
/** "%"는 금리(change는 %p 차이, changeRate는 null), "원"은 환율·코인, "$"는 대신 쓴 미국 ETF, "pt"는 지수. */
export type IndicatorUnit = "$" | "pt" | "%" | "원";
/** INTRADAY는 분 단위 추세선, DAILY는 일별 값. */
export type Granularity = "INTRADAY" | "DAILY";

export interface SeriesPoint {
  time: string;
  value: number;
}

export interface GlobalIndicator {
  id: GlobalIndicatorId;
  label: string;
  unit: IndicatorUnit;
  /** 대신 쓴 ETF, 일별 값 같은 사실. 없으면 null. */
  note: string | null;
  /** configured=true인데 null이면 조회에 실패한 것. */
  value: number | null;
  change: number | null;
  /** 소수 비율(0.0084 = 0.84%). 금리는 null. */
  changeRate: number | null;
  /** 이 지표 값의 시각. 화면의 신선도는 이것으로 본다. */
  asOf: string | null;
  granularity: Granularity;
  /** 추세선. 오래된 것부터. */
  series: SeriesPoint[];
  /** "토스증권", "FRED (일별)", "업비트", 꺼져 있으면 "출처 미설정", 실패면 "조회 실패". */
  source: string;
  configured: boolean;
  /** 시장 상태. 장이 없는 지표(금리, 환율, 코인)는 null. */
  status: SessionStatus | null;
  statusLabel: string | null;
}

export interface IndicatorGroup {
  id: IndicatorGroupId;
  label: string;
  indicators: GlobalIndicator[];
}

export interface GlobalIndicators {
  /** 응답을 만든 시각(요청 시각). 지표마다의 시각은 GlobalIndicator.asOf. */
  asOf: string;
  /** 항상 4묶음, 순서: US_RISK, RATES_FX, KR_INDEX, COMMODITY_CRYPTO. */
  groups: IndicatorGroup[];
}

// ---- 지수 히트맵 ----

/** 나스닥100은 구성 종목만 있고 비중 출처가 없어 히트맵이 없다(ADR-0015). */
export type HeatmapIndexId = "sp500" | "kospi200";

export interface HeatmapItem {
  symbol: string;
  name: string;
  /** 지수 안의 비중(%). 칸 넓이. */
  weight: number;
  /** 전일 대비 등락률(소수 비율, 0.012 = +1.2%). 시세를 못 받았으면 null. */
  changeRate: number | null;
}

export interface HeatmapSector {
  name: string;
  items: HeatmapItem[];
}

export interface Heatmap {
  index: HeatmapIndexId;
  label: string;
  asOf: string | null;
  /** 구성 종목 출처 문구. 번들 시드면 "시드"가 들어 있다. */
  source: string;
  sessionStatus: SessionStatus;
  sessionLabel: string;
  sectors: HeatmapSector[];
}

// ---- 자동매매(모의) ----

export type KillLevel = "NONE" | "PAUSE_ENTRIES" | "HALT";
export type KillAction = "PAUSE_ENTRIES" | "HALT" | "RESUME";

/** 한 시장의 지수 구성 종목 상태. usable이 false면 그 시장은 신규 진입을 하지 않는다(청산은 계속). */
export interface TradingMembership {
  market: MarketCode;
  usable: boolean;
  reason: string | null;
  /** 구성 종목을 마지막으로 받은 시각. */
  refreshedAt: string | null;
  memberCount: number;
}

/** 돌파 경로의 하루 한 번 훑기(시장별). barDate는 신호를 본 마지막 완결된 일봉의 날짜다. */
export interface TradingScan {
  market: MarketCode;
  barDate: string;
  finished: boolean;
  total: number;
  scanned: number;
  hits: number;
  rejections: Record<string, number>;
  finishedAt: string | null;
}

/** 진입 경로 하나(entry.judgment_sma, entry.breakout)의 마지막 순환 숫자. */
export interface TradingPath {
  id: string;
  enabled: boolean;
  candidates: number;
  entered: number;
  rejected: number;
  rejections: Record<string, number>;
  scans: TradingScan[];
}

/** 마지막 순환의 후보 선정 숫자. rejections는 사유별 건수(많은 순). 숫자는 판정 경로(A)의 것이고 경로별 숫자는 paths에 있다. */
export interface TradingSelection {
  /** INDEX_MEMBERS 또는 WATCHLIST. */
  scope: string;
  at: string;
  markets: TradingMembership[];
  candidates: string[];
  maxCandidates: number;
  qualified: number;
  passedMembership: number;
  entered: number;
  rejected: number;
  rejections: Record<string, number>;
  /** 마지막 순환이 후보를 평가하지 않았다면 그 이유(전체 정지, 평가 실패). 이때 숫자는 모두 0이다. */
  notEvaluated: string | null;
  paths: TradingPath[];
}

export interface TradingStatus {
  mode: string;
  heartbeatAt: string | null;
  heartbeatAgeSeconds: number | null;
  engineAlive: boolean;
  killLevel: KillLevel;
  killSwitchStopped: boolean;
  /** db, file, unreadable. */
  killSwitchSource: string | null;
  /** 앱이 읽은 요청(DB와 정지 파일). 버튼은 실효 단계가 아니라 이 값으로 정한다. */
  requestedKillLevel: KillLevel;
  /** 최근 순환에서 엔진이 본 단계. 최근 보고가 없으면 null. */
  engineKillLevel: KillLevel | null;
  killSwitchReason: string | null;
  rulesVersion: string | null;
  rulesHash: string | null;
  /** 입력 이름(quotes, judgments, indicators)별로 기준 시간보다 오래됐는가. */
  staleInputs: Record<string, boolean>;
  tossConfigured: boolean | null;
  entriesDisabledReason: string | null;
  lastCycleAt: string | null;
  lastCycleSummary: string | null;
  alerts: string[];
  /** 마지막 순환의 후보 선정 결과. 엔진이 아직 순환하지 않았으면 null. */
  selection: TradingSelection | null;
}

export interface TradingPosition {
  symbol: string;
  market: MarketCode;
  quantity: number;
  avgCost: number;
  lastPrice: number | null;
  returnPct: number | null;
  openedAt: string;
  entryRuleId: string;
  protectiveOrderPrice: number | null;
  /** 종목 이름. 못 찾으면 null. */
  name?: string | null;
  /** 청산 정책: FIXED(옛 고정 손절·익절) 또는 LEVEL(지지선 손절·추적 손절·저항선 목표). */
  exitPolicy: "FIXED" | "LEVEL";
  /** LEVEL의 현재 손절(보호 주문) 가격과 목표 가격. FIXED면 null. */
  stopPrice: number | null;
  targetPrice: number | null;
  /** 추적 손절이 시작됐는가. */
  trailing: boolean;
  /** 진입 이후 최고 종가(LEVEL만). */
  highestClose: number | null;
  /** 종목별 최대 보유 거래일. 규칙 파일 값을 따르면 null. */
  maxHoldingTradingDays: number | null;
}

export interface TradingLimits {
  date: string;
  ordersToday: number;
  maxOrdersPerDay: number;
  realizedPnlKrw: number;
  dailyLossKrw: number;
  holdings: number;
  maxHoldings: number;
  perSymbolMaxKrw: number;
  buysHalted: boolean;
}

export interface TradingOrder {
  id: string;
  mode: string;
  status: string;
  kind: string;
  ruleId: string;
  symbol: string;
  market: MarketCode;
  side: string;
  quantity: number;
  limitPrice: number;
  createdAt: string;
  reason: string | null;
  inputValues: Record<string, string>;
  judgmentIds: string[];
  limits: TradingLimits;
  fillPrice: number | null;
  optimisticFill: boolean | null;
  name?: string | null;
}

export interface ClosedTrade {
  symbol: string;
  market: MarketCode;
  quantity: number;
  entryPrice: number;
  exitPrice: number;
  entryAt: string;
  exitAt: string;
  entryRuleId: string;
  exitRuleId: string;
  netPnlKrw: number;
}

export interface RuleStat {
  ruleId: string;
  trades: number;
  wins: number;
  netPnlKrw: number;
}

export interface BacktestSummary {
  ranAt: string;
  ruleSetVersion: string;
  from: string | null;
  to: string | null;
  tradeCount: number;
  netPnlKrw: number;
  maxDrawdownKrw: number;
  winRate: number | null;
  byEntryRule: RuleStat[];
  byExitRule: RuleStat[];
  optimistic: boolean;
  priceOnly: boolean;
  note: string;
  ordersSubmitted: number;
  refusals: Record<string, number>;
  trades: ClosedTrade[];
  equityCurve: { at: string; pnlKrw: number }[];
  /** 이 실행에서 켠 진입 경로의 규칙 ID. 변형 기능 이전의 옛 기록은 빈 배열이다. */
  entryPaths: string[];
  /** FIXED(고정 손절·익절) 또는 LEVEL(지지선 손절·저항선 목표). 옛 기록은 null이다. */
  exitPolicy: "FIXED" | "LEVEL" | null;
  /** 켠 진입 경로(규칙 ID)마다 새로 연 보유 종목이 따른 청산 정책. 경로마다 다르면 exitPolicy는 null이다. 옛 기록은 비어 있다. */
  exitByPath?: Record<string, "FIXED" | "LEVEL">;
}

// ---- 차트 신호 측정 (ADR-0033). 가격만 쓴 측정이며 AI 판단이 아니다. 퍼센트 값은 퍼센트 단위다(0.61 = 0.61%). ----

export type SignalKind = "BREAKOUT" | "PULLBACK" | "REBOUND";

export interface ScoredSignal {
  symbol: string;
  market: "KR" | "US";
  barDate: string;
  entryDate: string;
  entryPrice: number;
  stopPrice: number;
  targetPrice: number;
  exitDate: string;
  exitPoint: string;
  exitPrice: number;
  exitRuleId: string;
  heldTradingDays: number;
  netReturnPct: number;
  membersReturnPct: number;
  excessOverMembersPct: number;
}

/** 신호 종류 하나를 시장 추세 관문을 끄거나 켜고 채점한 결과. 신호가 없으면 평균·신뢰구간·절반 평균이 null이다. */
export interface SignalKindScore {
  kind: SignalKind | string;
  ruleId: string;
  marketTrendGate: boolean;
  signals: number;
  days: number;
  meanExcessOverMembersPct: number | null;
  ci95LowerPct: number | null;
  ci95UpperPct: number | null;
  firstHalfMeanPct: number | null;
  secondHalfMeanPct: number | null;
  minSignals: number;
  passed: boolean;
  detected: number;
  overlapping: number;
  notEntered: Record<string, number>;
  notEnteredTotal: number;
  /** 관문을 켠 쪽에서만 있다. */
  trendGateBlocked: Record<string, number>;
  trendGateBlockedTotal: number;
  unfinished: number;
  unscored: number;
  exitRules: Record<string, number>;
  /** 최근 것부터 최대 500건. 통계는 모두로 낸다. */
  scored: ScoredSignal[];
  scoredTruncated: boolean;
}

export interface SignalScoreRun {
  ranAt: string;
  ruleSetVersion: string;
  from: string;
  to: string;
  /** 채점 대상(지수 구성 종목) 수. */
  targets: number;
  /** 종류마다 관문을 끈 것과 켠 것이 차례로 있다. */
  kinds: SignalKindScore[];
  /** 시장(KR, US)마다 받은 완결 지수 일봉 수. */
  indexBars: Record<string, number>;
  /** 지수 일봉을 받지 못한 시장과 그 예외 종류. */
  indexErrors: Record<string, string>;
  note: string;
}

export interface RollingWindow {
  from: string;
  to: string;
  tradeCount: number;
  netPnlKrw: number;
  maxDrawdownKrw: number;
  winRate: number | null;
}

export interface RollingRun {
  marketTrendGate: boolean;
  windowCount: number;
  positiveWindows: number;
  medianNetPnlKrw: number | null;
  medianMaxDrawdownKrw: number | null;
  drawdownLimitKrw: number;
  medianPositive: boolean;
  mostlyPositive: boolean;
  drawdownWithinLimit: boolean;
  passed: boolean;
  windows: RollingWindow[];
}

export interface RollingBacktestRun {
  ranAt: string;
  ruleSetVersion: string;
  from: string;
  to: string;
  entryPaths: string[];
  exitByPath: Record<string, string>;
  chartFilter: boolean;
  windowDays: number;
  stepTradingDays: number;
  /** 관문을 끈 실행과 켠 실행. 요청에서 하나만 골랐으면 하나다. */
  runs: RollingRun[];
  indexBars: Record<string, number>;
  indexErrors: Record<string, string>;
  note: string;
}

export interface RollingBacktestRequest {
  from?: string;
  to?: string;
  entryPaths?: string[];
  exitPolicy?: "FIXED" | "LEVEL";
  chartFilter?: boolean;
  /** 비우면 끈 것과 켠 것을 둘 다 돌린다. */
  marketTrendGate?: boolean;
}

export interface GoLiveCriterion {
  id: string;
  title: string;
  current: number | null;
  target: number | null;
  unit: string;
  met: boolean;
  note: string;
}

export interface GoLiveGate {
  criteria: GoLiveCriterion[];
  allMet: boolean;
}

// ---- 에이전트 팀 (ADR-0021) ----

export type AgentKind = "DISCLOSURE" | "MARKET_MOOD" | "TRADE_OPINION" | "OPINION_REVIEW";

/** 협의의 단계(ADR-0022). 협의 밖의 메시지(옛 한 번짜리 의견 포함)는 null. */
export type DeliberationStep = "DRAFT" | "REVIEW" | "FINAL";

export interface AgentStats {
  agent: AgentKind;
  messages: number;
  withheld: number;
  late: number;
  withheldRate: number | null;
  latencyP50Ms: number | null;
  latencyP95Ms: number | null;
  rejected: number;
  /** 버린 출력 / (메시지 + 버린 출력). 0.05를 넘으면 경고한다. */
  rejectedRate: number | null;
}

export interface RejectionCount {
  agent: AgentKind;
  reason: string;
  count: number;
}

/** 의견 대기열의 마지막 상태(서버 메모리). 켜진 뒤 한 번도 훑지 않았으면 at이 null. */
export interface OpinionQueue {
  at: string | null;
  enabled: boolean;
  queued: number;
  running: number;
  waitingCooldown: number;
  deferred: number;
  skippedLate: number;
  droppedQueueFull: number;
  givenUp: number;
  notEligible: Record<string, number>;
  lastFailure: string | null;
  opinionsSinceStart: number;
}

export interface AgentSummary {
  since: string;
  llmModelId: string;
  llmEnabled: boolean;
  agents: AgentStats[];
  rejections: RejectionCount[];
  opinionQueue: OpinionQueue;
  alerts: string[];
}

/** 에이전트 메시지 한 건. label은 저장한 주 값(positive, risk_off, buy 등), reasons는 모델이 쓴 근거(표시용). */
export interface AgentMessage {
  id: string;
  agent: AgentKind;
  modelId: string;
  promptVersion: string;
  ruleVersion: string | null;
  market: MarketCode;
  symbol: string | null;
  name: string | null;
  sessionDate: string | null;
  subjectArticleId: string | null;
  triggerClusterId: string | null;
  label: string;
  probability: number;
  threshold: number;
  withheld: boolean;
  late: boolean;
  reasons: string[];
  details: Record<string, unknown>;
  triggerKind: string;
  latencyMs: number | null;
  createdAt: string;
  /** 협의 ID. 협의 밖의 메시지는 null. */
  deliberationId: string | null;
  step: DeliberationStep | null;
  /** 검토가 반박하지 않아 초안을 그대로 최종으로 삼았다(최종 단계만 true일 수 있다). */
  copiedFromDraft: boolean;
}

export type FollowUpRequestCode = "DISCLOSURE_CHECK" | "LONGER_CHART" | "SECTOR_MOVE";

/** 되묻기로 코드가 가져온 사실. 숫자와 enum뿐이다. */
export interface FollowUpFacts {
  request: FollowUpRequestCode;
  status: "done" | "nothing_found" | "unavailable";
  /** 요청했지만 예산(협의당 1번) 때문에 돌리지 않은 코드. */
  skipped: string[];
  disclosure?: { impact?: string; probability?: number; category: string; materiality: string; withheld?: boolean } | null;
  chart60?: { asOfBar: string; bars: number; return60dPct: number; smaGapPct60: number; fromHigh60Pct: number; fromLow60Pct: number } | null;
  sector?: { scope: "sector" | "index"; peers: number; peerMeanExcess5dPct: number; symbolExcess5dPct: number | null } | null;
}

export interface DeliberationFlow {
  id: string;
  /** 최종이 있으면 true. false는 검토나 최종 단계가 실패해 최종 없이 닫힌 협의(엔진은 쓰지 않는다). */
  complete: boolean;
  /** DRAFT, REVIEW, FINAL 순서. 있는 것만. */
  steps: AgentMessage[];
  /** 검토와 최종 사이에 코드가 가져온 사실. 요청이 없었거나 최종을 초안에서 옮겼으면 null. */
  followUp: FollowUpFacts | null;
  /** 같은 사건 묶음의 한 번짜리 의견(opinion-v2). 협의를 부르고 비교용으로 채점한다. 엔진은 최종(opinion-v3)을 쓴다. */
  oneShot: AgentMessage | null;
}

export interface FlowArticle {
  id: string;
  title: string;
  url: string;
  sourceType: string;
  publisher: string | null;
  publishedAt: string;
}

export interface FlowJudgment {
  id: string;
  articleId: string;
  modelId: string;
  promptVersion: string;
  verdict: Verdict;
  label: string;
  probability: number;
  withheld: boolean;
  late: boolean;
  reason: string | null;
  judgedAt: string;
}

export interface FlowCluster {
  id: string;
  kind: "NEWS" | "DISCLOSURE";
  market: MarketCode;
  symbol: string | null;
  firstArticleId: string;
  firstPublishedAt: string;
  articleCount: number;
  algorithmVersion: string;
  /** 이 메시지를 부른 묶음. */
  trigger: boolean;
}

export interface FlowOrder {
  id: string;
  mode: string;
  status: string;
  ruleId: string;
  side: string;
  symbol: string;
  market: MarketCode;
  quantity: number;
  limitPrice: number;
  fillPrice: number | null;
  createdAt: string;
  agentMessageIds: string[];
}

/** 메시지 하나의 흐름. upstream은 이 메시지가 입력으로 쓴 메시지, downstream은 이 메시지를 입력으로 쓴 메시지. */
export interface AgentFlow {
  message: AgentMessage;
  inputs: { kind: string; ref: string }[];
  upstream: AgentMessage[];
  downstream: AgentMessage[];
  articles: FlowArticle[];
  judgments: FlowJudgment[];
  clusters: FlowCluster[];
  indicators: { id: string; observedAt: string | null }[];
  orders: FlowOrder[];
  /** 주문을 찾으려고 훑은 최근 주문 수. */
  ordersScanned: number;
  /** 고른 메시지가 협의의 단계이면 그 협의 전체. */
  deliberation: DeliberationFlow | null;
}

export interface AgentAccuracyRow {
  agent: AgentKind;
  /** main, combined, numeric, llm, draft(협의 초안) */
  variant: string;
  modelId: string;
  promptVersion: string;
  horizonDays: number;
  judged: number;
  hits: number;
  hitRate: number | null;
  withheld: number;
  late: number;
  meanExcess: number | null;
}

export interface MoodBaseline {
  market: MarketCode;
  days: number;
  upDays: number;
  upRate: number | null;
}

export interface PathSample {
  /** judgment 또는 opinion */
  path: string;
  /** positive·negative(판정), buy·sell(의견) */
  label: string;
  n: number;
  hitRate: number | null;
  meanExcess: number | null;
  meanNetExcess: number | null;
  ci95LowerNetExcess: number | null;
  symbols: number;
  days: number;
}

export interface SameEventCell {
  /** positive, negative, neutral, withheld, none */
  judgment: string;
  /** buy, sell, hold */
  opinion: string;
  pairs: number;
  judgmentScored: number;
  judgmentHits: number;
  opinionScored: number;
  opinionHits: number;
}

export interface AgentAccuracy {
  rows: AgentAccuracyRow[];
  moodBaseline: MoodBaseline[];
  comparisonSince: string | null;
  independent: PathSample[];
  sameEvent: SameEventCell[];
  notes: string[];
  deliberation: DeliberationComparison;
}

/** 협의의 초안과 최종을 같은 짝으로 비교한 줄(ADR-0022 4절). */
export interface DeliberationPairRow {
  /** all: 완료된 협의 전체, review: key challenged|unchallenged, challenge: key = 반박 코드, followUp: key = 되묻기 코드 */
  group: "all" | "review" | "challenge" | "followUp";
  key: string;
  /** 초안과 최종이 모두 5거래일로 채점된 짝(늦음 제외). */
  n: number;
  draftHits: number;
  finalHits: number;
  draftHitRate: number | null;
  finalHitRate: number | null;
  /** 최종은 맞고 초안은 틀린 짝. */
  finalBetter: number;
  /** 초안은 맞고 최종은 틀린 짝. */
  finalWorse: number;
  finalBetterRate: number | null;
}

/** 검토 에이전트 자체의 적중. */
export interface ReviewHits {
  challengedN: number;
  /** 반박한 협의 가운데 초안이 틀렸던 수(반박이 맞았다). */
  challengeRight: number;
  challengeRightRate: number | null;
  unchallengedN: number;
  /** 반박하지 않은 협의 가운데 초안이 맞았던 수. */
  noChallengeRight: number;
  noChallengeRightRate: number | null;
}

export interface DeliberationComparison {
  rows: DeliberationPairRow[];
  review: ReviewHits;
  notes: string[];
}
