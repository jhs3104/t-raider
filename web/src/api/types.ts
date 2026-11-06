// Task 12 화면용 API의 JSON 모양을 그대로 옮겼다(app/.../support/web/ApiModels.kt).
// 시각은 ISO-8601 UTC 문자열, BigDecimal은 JSON 숫자, 비율은 소수(-0.0112 = -1.12%), 빈 값은 null.

export type Verdict = "POSITIVE" | "NEGATIVE" | "NEUTRAL";
export type Impact = Verdict;
export type SourceType = "NAVER_NEWS" | "DART" | "EDGAR";
export type SessionStatus = "PRE_OPEN" | "OPEN" | "CLOSED" | "HOLIDAY";
export type MarketCode = "KR" | "US";
export type IndexId = "NASDAQ_COMPOSITE" | "SP500" | "NASDAQ100" | "KOSPI200_NIGHT_FUTURES" | "KOSPI";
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

export interface UsImpact {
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
}

export interface ThemeRow {
  themeId: string;
  name: string;
  articles7d: number;
  growth: number | null;
  positiveRatio: number | null;
  symbols: string[];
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
  judgments: CandleJudgment[];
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

export interface CollectionGap {
  source: string;
  query: string | null;
  from: string;
  to: string;
  reason: string;
}

export interface ModelUsage {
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
