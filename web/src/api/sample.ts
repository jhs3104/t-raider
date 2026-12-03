// 서버가 꺼져 있을 때 화면을 채우는 예시 데이터. 숫자와 기사는 승인된 시안의 예시 값이다.
// 실제 데이터가 아니므로 이 데이터를 쓰는 화면에는 항상 "예시 데이터" 배지가 붙는다.
import type {
  AgentAccuracy,
  AgentFlow,
  AgentKind,
  AgentMessage,
  AgentSummary,
  DeliberationFlow,
  DeliberationPairRow,
  DeliberationStep,
  BacktestSummary,
  ClosedTrade,
  RollingBacktestRun,
  RollingWindow,
  SignalKindScore,
  SignalScoreRun,
  GoLiveGate,
  TradingLimits,
  TradingOrder,
  TradingPosition,
  TradingStatus,
  Accuracy,
  AccuracyRow,
  Briefing,
  CandleInterval,
  Candles,
  GlobalIndicatorId,
  GlobalIndicators,
  Heatmap,
  HeatmapIndexId,
  Granularity,
  SessionStatus,
  Horizon,
  IndicatorGroupId,
  IndicatorUnit,
  Judgment,
  NewsItem,
  NewsQuery,
  Overview,
  SeriesPoint,
  Status,
  ThemeCandidate,
  ThemeRow,
  WatchlistItem,
} from "./types";
import type { LabelEntry, LabelQueueItem, ModelCheckReport, ModelCheckStatus, ModelScore } from "./types.modelcheck";

const MIN = 60_000;
const ago = (now: Date, minutes: number) => new Date(now.getTime() - minutes * MIN).toISOString();

function judgment(modelId: string, verdict: Judgment["verdict"], probability: number, reason: string | null, late = false): Judgment {
  const withheld = probability < 0.6;
  const label = withheld ? "판단 보류" : verdict === "POSITIVE" ? "호재" : verdict === "NEGATIVE" ? "악재" : "중립";
  return { modelId, verdict, label, probability, withheld, reason, late };
}

function sampleNewsAll(now: Date): NewsItem[] {
  const items: NewsItem[] = [
    {
      articleId: "sample-1",
      title: "OO전자, 3분기 영업이익 시장 예상 웃돌아",
      url: "https://example.com/sample/1",
      publisher: null,
      sourceType: "DART",
      publishedAt: ago(now, 10),
      symbols: [{ symbol: "000001", name: "OO전자" }],
      owned: true,
      judgment: judgment("jev", "POSITIVE", 0.86, "영업이익이 시장 예상치를 웃돌았다는 공시라 단기 호재로 본다"),
      otherJudgments: [judgment("ollama:qwen2.5-14b", "POSITIVE", 0.78, "영업이익이 시장 예상치를 웃돌았다는 공시라 단기 호재로 본다")],
    },
    {
      articleId: "sample-2",
      title: "미 국채금리 급등에 기술주 약세",
      url: "https://example.com/sample/2",
      publisher: "Reuters",
      sourceType: "YONHAP_RSS",
      publishedAt: ago(now, 32),
      symbols: [{ symbol: "NVDA", name: "엔비디아" }],
      owned: true,
      judgment: judgment("jev", "NEGATIVE", 0.78, "금리 상승은 성장주 밸류에이션에 부담이다"),
      otherJudgments: [judgment("ollama:qwen2.5-14b", "NEGATIVE", 0.71, "금리 상승은 성장주 밸류에이션에 부담이다")],
    },
    {
      articleId: "sample-3",
      title: "XX바이오, 임상 2상 일정 공개",
      url: "https://example.com/sample/3",
      publisher: "연합뉴스",
      sourceType: "YONHAP_RSS",
      publishedAt: ago(now, 64),
      symbols: [{ symbol: "000002", name: "XX바이오" }],
      owned: false,
      judgment: judgment("jev", "POSITIVE", 0.52, "일정 공개만으로는 결과를 알 수 없다"),
      otherJudgments: [judgment("ollama:qwen2.5-14b", "NEUTRAL", 0.61, "일정 공개만으로는 결과를 알 수 없다")],
    },
    {
      articleId: "sample-4",
      title: "Tesla, 유럽 판매량 반등",
      url: "https://example.com/sample/4",
      publisher: null,
      sourceType: "EDGAR",
      publishedAt: ago(now, 125),
      symbols: [{ symbol: "TSLA", name: "테슬라" }],
      owned: false,
      judgment: judgment("jev", "POSITIVE", 0.74, "판매량 반등은 실적 기대를 높인다"),
      otherJudgments: [],
    },
    {
      articleId: "sample-5",
      title: "국제 유가 급등, 중동 긴장 고조",
      url: "https://example.com/sample/5",
      publisher: "연합뉴스",
      sourceType: "YONHAP_RSS",
      publishedAt: ago(now, 410),
      symbols: [],
      owned: false,
      judgment: judgment("jev", "NEGATIVE", 0.69, "유가 상승은 국내 제조업 비용 부담으로 이어진다", true),
      otherJudgments: [],
    },
    {
      // 같은 기사를 한투 국내와 연합뉴스가 함께 줘서 한 줄로 합친 예(ADR-0025). 대표인 한투 줄에는 링크가 없어 연합 링크를 쓴다.
      articleId: "sample-7",
      title: "OO전자, 차세대 메모리 양산 시점 앞당겨",
      url: "",
      publisher: null,
      sourceType: "KIS_NEWS_KR",
      publishedAt: ago(now, 22),
      symbols: [{ symbol: "000001", name: "OO전자" }],
      owned: true,
      judgment: judgment("jev", "POSITIVE", 0.71, "양산 시점이 당겨지면 실적 반영도 빨라진다"),
      otherJudgments: [judgment("ollama:qwen2.5-14b", "POSITIVE", 0.66, "양산 시점이 당겨지면 실적 반영도 빨라진다")],
      sources: [
        { sourceType: "KIS_NEWS_KR", publisher: null, url: "" },
        { sourceType: "YONHAP_RSS", publisher: "연합뉴스", url: "https://example.com/sample/7" },
      ],
    },
    {
      articleId: "sample-6",
      title: "SK하이닉스, 신규 설비투자 계획 발표",
      url: "https://example.com/sample/6",
      publisher: "연합뉴스",
      sourceType: "YONHAP_RSS",
      publishedAt: ago(now, 15),
      symbols: [{ symbol: "000660", name: "SK하이닉스" }],
      owned: false,
      judgment: null,
      otherJudgments: [],
    },
  ];
  return items.sort((a, b) => b.publishedAt.localeCompare(a.publishedAt));
}

export function sampleNews(q: NewsQuery = {}, now = new Date()): NewsItem[] {
  return sampleNewsAll(now).filter((n) => {
    const j = n.judgment;
    if (q.verdict === "WITHHELD" && !j?.withheld) return false;
    if ((q.verdict === "POSITIVE" || q.verdict === "NEGATIVE") && (!j || j.withheld || j.verdict !== q.verdict)) return false;
    if (q.owned && !n.owned) return false;
    if (q.market === "KR" && !n.symbols.some((s) => /^\d{6}$/.test(s.symbol))) return false;
    if (q.market === "US" && !n.symbols.some((s) => /^[A-Z.]+$/.test(s.symbol))) return false;
    return true;
  });
}

export function sampleBriefings(now = new Date()): Briefing[] {
  return [
    {
      category: "RATES",
      categoryLabel: "금리",
      summary: "미 연준이 금리 동결을 시사했다. 시장은 연내 인하 기대를 낮추는 분위기다.",
      krImpact: "NEGATIVE",
      usImpact: "NEGATIVE",
      sourceArticleIds: ["sample-2"],
      generatedAt: ago(now, 40),
      modelId: "ollama:qwen2.5-14b",
    },
    {
      category: "OIL",
      categoryLabel: "유가",
      summary: "중동 긴장으로 국제 유가가 올랐다. 정유주에는 우호적이고 항공·화학에는 부담이다.",
      krImpact: "NEGATIVE",
      usImpact: "NEUTRAL",
      sourceArticleIds: ["sample-5"],
      generatedAt: ago(now, 40),
      modelId: "ollama:qwen2.5-14b",
    },
    {
      category: "TRADE",
      categoryLabel: "무역·관세",
      summary: "미국이 일부 품목의 관세 인상을 발표했다. 수출 비중이 큰 업종에 부담이 될 수 있다.",
      krImpact: "NEGATIVE",
      usImpact: "NEUTRAL",
      sourceArticleIds: [],
      generatedAt: ago(now, 40),
      modelId: "ollama:qwen2.5-14b",
    },
  ];
}

export function sampleThemes(): ThemeRow[] {
  return [
    { themeId: "ai-semiconductor", name: "AI 반도체", articles7d: 42, growth: 0.35, positiveRatio: 0.64, symbols: [{ symbol: "000001", name: "OO전자" }, { symbol: "000660", name: "SK하이닉스" }, { symbol: "NVDA", name: "엔비디아" }] },
    { themeId: "battery", name: "2차전지", articles7d: 18, growth: -0.12, positiveRatio: 0.41, symbols: [{ symbol: "000003", name: "OO배터리" }] },
    { themeId: "defense", name: "방산", articles7d: 11, growth: 0.1, positiveRatio: 0.73, symbols: [] },
    { themeId: "nuclear", name: "원전", articles7d: 7, growth: null, positiveRatio: 0.57, symbols: [] },
    { themeId: "bio", name: "바이오", articles7d: 3, growth: -0.4, positiveRatio: 0.33, symbols: [{ symbol: "000002", name: "XX바이오" }] },
  ];
}

export function sampleThemeCandidates(now = new Date()): ThemeCandidate[] {
  return [{ name: "우주항공", firstSeenAt: ago(now, 60 * 30), articleCount: 4, status: "PROPOSED" }];
}

export function sampleOverview(now = new Date()): Overview {
  const asOf = now.toISOString();
  return {
    asOf,
    indices: [
      { id: "NASDAQ_COMPOSITE", label: "나스닥", value: 22104.3, change: -251.2, changeRate: -0.0112, status: "CLOSED", statusLabel: "마감", source: "예시", configured: true, asOf },
      { id: "SP500", label: "S&P500", value: 6712.8, change: -42.5, changeRate: -0.0063, status: "CLOSED", statusLabel: "마감", source: "예시", configured: true, asOf },
      { id: "NASDAQ100", label: "나스닥100", value: 24880.1, change: -302.0, changeRate: -0.012, status: "CLOSED", statusLabel: "마감", source: "예시", configured: true, asOf },
      { id: "KOSPI200_NIGHT_FUTURES", label: "코스피200 야간선물", value: 512.4, change: -2.1, changeRate: -0.0041, status: "CLOSED", statusLabel: "마감", source: "예시", configured: true, asOf },
      { id: "KOSPI", label: "코스피", value: 3981.6, change: 33.2, changeRate: 0.0084, status: "OPEN", statusLabel: "장중", source: "예시", configured: true, asOf },
    ],
    usImpact: { nasdaqChangeRate: -0.0112, nightFuturesChangeRate: -0.0041, text: "나스닥 -1.12% (11월 6일 종가), 야간선물 -0.41%" },
    news: sampleNewsAll(now),
    themes: sampleThemes(),
    briefings: sampleBriefings(now),
    sources: sampleStatus(now).sources,
  };
}

/** 종목·날짜로 정해지는 예시 봉. */
export function sampleCandles(symbol: string, interval: CandleInterval, count: number, now = new Date(), before?: string): Candles {
  const step = interval === "1d" ? 86_400 : 60;
  const newest = before ? new Date(before).getTime() / 1000 - 1 : now.getTime() / 1000;
  const end = Math.floor(newest / step) * step;
  let seed = 0;
  for (const ch of symbol) seed = (seed * 31 + ch.charCodeAt(0)) % 997;
  const base = 10_000 + seed * 40;
  const level = (i: number) => base * (1 + 0.04 * Math.sin((i + seed) / 7) + 0.012 * Math.sin((i + seed) / 2.3));
  const candles = Array.from({ length: count }, (_, k) => {
    const t = end - (count - 1 - k) * step;
    const i = t / step;
    const open = level(i - 1);
    const close = level(i);
    return {
      time: new Date(t * 1000).toISOString(),
      open: round(open),
      high: round(Math.max(open, close) * 1.006),
      low: round(Math.min(open, close) * 0.994),
      close: round(close),
      volume: 100_000 + ((seed * 37 + i * 11) % 50_000),
    };
  });
  const nextBefore = candles[0]!.time;
  // 더 이전 쪽에는 판정을 다시 주지 않는다(서버와 같은 규칙).
  if (before) return { candles, judgments: [], name: null, nextBefore };
  const news = sampleNewsAll(now).filter((n) => n.symbols.some((s) => s.symbol === symbol) && n.judgment);
  const judgments = news.flatMap((n) =>
    [n.judgment!, ...n.otherJudgments].map((j) => ({
      articleId: n.articleId,
      title: n.title,
      modelId: j.modelId,
      verdict: j.verdict,
      label: j.label,
      probability: j.probability,
      withheld: j.withheld,
      late: j.late,
      publishedAt: n.publishedAt,
      judgedAt: n.publishedAt,
    })),
  );
  // 예시는 기사 상한에 걸리지 않으므로 첫 봉부터 다 들어 있다. 주 판정자는 예시 뉴스의 대표 판정 모델이다.
  return { candles, judgments, primaryModelId: news[0]?.judgment?.modelId ?? null, judgmentsFrom: candles[0]!.time, name: null, nextBefore };
}

const round = (v: number) => Math.round(v * 100) / 100;

function row(key: string, judged: number, hits: number): AccuracyRow {
  return { key, judged, hits, hitRate: judged === 0 ? null : hits / judged };
}

export function sampleAccuracy(horizon: Horizon, includeLate: boolean): Accuracy {
  const extra = includeLate ? 6 : 0;
  const h = horizon === 1 ? 0 : 3;
  return {
    horizon,
    includeLate,
    byModel: [row("jev", 64 + extra, 37 + h + (extra ? 3 : 0)), row("kev", 58 + extra, 31 + h), row("ollama:qwen2.5-14b", 61 + extra, 30 + h)],
    byProbabilityBucket: [
      row("0.5-0.6", 0, 0),
      row("0.6-0.7", 38, 20 + h),
      row("0.7-0.8", 41, 24 + h),
      row("0.8-0.9", 22 + extra, 15),
      row("0.9-1.0", 9, 7),
    ],
    byMarket: [row("KR", 71 + extra, 40 + h), row("US", 39, 21)],
    actionableByModel: [row("jev", 22, 14), row("kev", 17, 9), row("ollama:qwen2.5-14b", 12, 6)],
    chartJudgment: [{ ...row("ollama:qwen2.5-14b", 18, 10), withheld: 4 }],
  };
}

export function sampleWatchlist(now = new Date()): WatchlistItem[] {
  return [
    { symbol: "TSLA", market: "US", name: "테슬라", addedAt: ago(now, 60 * 24 * 3) },
    { symbol: "000660", market: "KR", name: "SK하이닉스", addedAt: ago(now, 60 * 24 * 2) },
  ];
}

export function sampleStatus(now = new Date()): Status {
  return {
    sources: [
      { name: "토스증권", configured: true, lastSuccessAt: null, lastError: null },
      { name: "네이버 뉴스", configured: true, lastSuccessAt: ago(now, 3), lastError: null },
      { name: "DART", configured: true, lastSuccessAt: ago(now, 8), lastError: null },
      { name: "SEC EDGAR", configured: true, lastSuccessAt: ago(now, 12), lastError: null },
      { name: "FRED", configured: false, lastSuccessAt: null, lastError: null },
      { name: "Ollama", configured: true, lastSuccessAt: null, lastError: null },
      { name: "jev", configured: true, lastSuccessAt: null, lastError: null },
      { name: "ollama:qwen2.5-14b", configured: true, lastSuccessAt: null, lastError: null },
    ],
    gaps: [{ source: "네이버 뉴스", query: "SK하이닉스", from: ago(now, 60 * 30), to: ago(now, 60 * 22), reason: "검색 결과 상한(1,000건)에 걸려 일부를 넘겨 보지 못함" }],
    models: [
      { modelId: "jev", enabled: true, callsThisMonth: 1240, limit: 3000 },
      { modelId: "ollama:qwen2.5-14b", enabled: true, callsThisMonth: 1310, limit: null },
    ],
  };
}

// ---- 글로벌 지표: 이름·단위·메모는 서버(GlobalIndicatorId)와 같고, 숫자와 추세선은 예시다 ----

type SampleIndicatorRow = [GlobalIndicatorId, string, IndicatorUnit, string | null, number, number, Granularity];

const SAMPLE_INDICATOR_GROUPS: { id: IndicatorGroupId; label: string; rows: SampleIndicatorRow[] }[] = [
  {
    id: "US_RISK",
    label: "미국 위험 신호",
    rows: [
      ["NASDAQ100", "나스닥100", "$", "QQQ ETF로 대신", 518.4, -6.2, "INTRADAY"],
      ["SEMICONDUCTOR", "반도체", "$", "SOX 지수 대신 SOXX ETF", 254.1, -4.85, "INTRADAY"],
      ["VIX", "VIX 변동성", "pt", "FRED 일별 종가", 21.35, 1.42, "DAILY"],
    ],
  },
  {
    id: "RATES_FX",
    label: "금리 · 환율",
    rows: [
      ["US_10Y", "미 10년물 금리", "%", "FRED 일별", 4.38, 0.04, "DAILY"],
      ["US_2Y", "미 2년물 금리", "%", "FRED 일별", 3.91, 0.02, "DAILY"],
      ["KR_BOND_3Y", "한국 국채 3년", "%", "일별", 2.84, -0.01, "DAILY"],
      ["KR_BOND_10Y", "한국 국채 10년", "%", "일별", 3.12, 0.02, "DAILY"],
      ["DOLLAR", "달러", "$", "달러 인덱스 대신 UUP ETF", 28.62, 0.09, "INTRADAY"],
      ["USD_KRW", "원/달러 환율", "원", "토스 참고 환율", 1384.9, 4.9, "INTRADAY"],
    ],
  },
  {
    id: "KR_INDEX",
    label: "국내 지수",
    rows: [
      ["KOSPI", "코스피", "pt", null, 3981.6, 33.2, "INTRADAY"],
      ["KOSDAQ", "코스닥", "pt", null, 902.45, -3.18, "INTRADAY"],
      ["KOREA_ETF", "한국 ETF (EWY)", "$", "미국 상장 한국 ETF · 환율 포함", 71.3, 0.85, "INTRADAY"],
    ],
  },
  {
    id: "COMMODITY_CRYPTO",
    label: "원자재 · 코인",
    rows: [
      ["GOLD", "금", "$", "GLD ETF로 대신", 312.8, 1.45, "INTRADAY"],
      ["OIL", "WTI 유가", "$", "USO ETF로 대신", 73.15, -0.62, "INTRADAY"],
      ["BITCOIN", "비트코인", "원", "업비트 원화 · 24시간 거래", 133_450_000, -1_550_000, "INTRADAY"],
      ["ETHEREUM", "이더리움", "원", "업비트 원화 · 24시간 거래", 4_850_000, 50_000, "INTRADAY"],
    ],
  },
];

/** 전일 값에서 현재 값으로 걸어오는 선에 흔들림을 얹은 예시 추세선. 마지막 점이 현재 값이다. */
function sampleSeries(value: number, change: number, granularity: Granularity, seed: number, now: Date): SeriesPoint[] {
  const daily = granularity === "DAILY";
  const count = daily ? 30 : 48;
  const step = daily ? 24 * 60 * MIN : 10 * MIN;
  const previous = value - change;
  return Array.from({ length: count }, (_, i) => {
    const progress = i / (count - 1);
    const wobble = Math.sin((i + seed) / 3) * Math.abs(change) * 0.6 * (1 - progress);
    const v = i === count - 1 ? value : previous + change * progress + wobble;
    return { time: new Date(now.getTime() - (count - 1 - i) * step).toISOString(), value: Math.round(v * 1000) / 1000 };
  });
}

const US_ETF_IDS: GlobalIndicatorId[] = ["NASDAQ100", "SEMICONDUCTOR", "DOLLAR", "GOLD", "OIL", "KOREA_ETF"];
const KR_IDS: GlobalIndicatorId[] = ["KOSPI", "KOSDAQ", "KR_BOND_3Y", "KR_BOND_10Y"];

/** 예시 장 상태: 한국은 평일 09:00~15:30 장중, 미국 ETF는 한국 평일 낮이면 주간거래, 뉴욕 정규장이면 장중, 그 밖에는 마감. */
function indicatorSession(id: GlobalIndicatorId, now: Date): SessionStatus | null {
  const kst = new Date(now.getTime() + 9 * 3600_000);
  const minutes = kst.getUTCHours() * 60 + kst.getUTCMinutes();
  const weekday = kst.getUTCDay() >= 1 && kst.getUTCDay() <= 5;
  if (KR_IDS.includes(id)) {
    if (!weekday) return "CLOSED";
    return minutes < 9 * 60 ? "PRE_OPEN" : minutes < 15 * 60 + 30 ? "OPEN" : "CLOSED";
  }
  if (US_ETF_IDS.includes(id)) {
    // 한국 22:30~05:00(서머타임 기준)이 뉴욕 정규장.
    if (minutes >= 22 * 60 + 30 || minutes < 5 * 60) return "OPEN";
    return weekday && minutes >= 10 * 60 && minutes < 18 * 60 ? "DAY_MARKET" : "CLOSED";
  }
  return null;
}

const SESSION_LABEL: Record<SessionStatus, string> = { PRE_OPEN: "개장 전", OPEN: "장중", DAY_MARKET: "주간거래", CLOSED: "마감", HOLIDAY: "휴장" };

export function sampleGlobalIndicators(now = new Date()): GlobalIndicators {
  const asOf = now.toISOString();
  let seed = 0;
  return {
    asOf,
    groups: SAMPLE_INDICATOR_GROUPS.map((g) => ({
      id: g.id,
      label: g.label,
      indicators: g.rows.map(([id, label, unit, note, value, change, granularity]) => {
        const status = indicatorSession(id, now);
        return {
        id,
        label,
        unit,
        note,
        value,
        change,
        // 금리는 %p 차이만 있다(서버와 같음).
        changeRate: unit === "%" ? null : Math.round((change / (value - change)) * 10_000) / 10_000,
        asOf,
        granularity,
        series: sampleSeries(value, change, granularity, seed++, now),
        source: "예시",
        configured: true,
        status,
        statusLabel: status ? SESSION_LABEL[status] : null,
        };
      }),
    })),
  };
}

// ---- 히트맵 예시 ----

const SAMPLE_HEATMAP: Record<HeatmapIndexId, { label: string; market: "KR" | "US"; sectors: [string, [string, string, number, number | null][]][] }> = {
  sp500: {
    label: "S&P500",
    market: "US",
    sectors: [
      ["정보기술", [["AAPL", "Apple Inc", 7.9, 0.006], ["NVDA", "Nvidia Corp", 6.6, 0.021], ["MSFT", "Microsoft Corp", 6.2, -0.004], ["AVGO", "Broadcom Inc", 2.3, 0.013], ["AMD", "Advanced Micro Devices", 0.7, -0.018]]],
      ["커뮤니케이션서비스", [["GOOGL", "Alphabet Inc Cl A", 2.6, 0.003], ["META", "Meta Platforms Inc", 2.2, -0.009], ["NFLX", "Netflix Inc", 0.9, 0.0]]],
      ["경기소비재", [["AMZN", "Amazon.Com Inc", 4.0, 0.011], ["TSLA", "Tesla Inc", 2.0, -0.027], ["HD", "Home Depot Inc", 0.6, null]]],
      ["금융", [["BRK.B", "Berkshire Hathaway Inc Class B", 1.6, 0.002], ["JPM", "Jpmorgan Chase & Co", 1.5, 0.007], ["V", "Visa Inc Class A", 1.0, -0.001]]],
      ["헬스케어", [["LLY", "Eli Lilly & Co", 1.4, -0.012], ["UNH", "Unitedhealth Group Inc", 0.9, 0.004]]],
      ["에너지", [["XOM", "Exxon Mobil Corp", 0.9, 0.016]]],
    ],
  },
  kospi200: {
    label: "코스피200",
    market: "KR",
    sectors: [
      ["정보기술", [["005930", "삼성전자", 24, 0.012], ["000660", "SK하이닉스", 9, 0.025], ["006400", "삼성SDI", 0.9, -0.014]]],
      ["경기소비재", [["005380", "현대차", 2.6, -0.006], ["000270", "기아", 2.0, -0.002]]],
      ["금융", [["105560", "KB금융", 1.8, 0.004], ["055550", "신한지주", 1.4, 0.001]]],
      ["헬스케어", [["207940", "삼성바이오로직스", 2.8, null], ["068270", "셀트리온", 1.7, -0.021]]],
    ],
  },
};

export function sampleHeatmap(index: HeatmapIndexId, now = new Date()): Heatmap {
  const s = SAMPLE_HEATMAP[index];
  return {
    index,
    label: s.label,
    asOf: now.toISOString(),
    source: "예시 데이터",
    sessionStatus: "CLOSED",
    sessionLabel: SESSION_LABEL.CLOSED,
    sectors: s.sectors.map(([name, items]) => ({ name, items: items.map(([symbol, itemName, weight, changeRate]) => ({ symbol, name: itemName, weight, changeRate })) })),
  };
}

// ---- 판정 모델 확인 관문: 대기열에는 모델의 답이 없다 ----

export function sampleModelCheckQueue(market?: "KR" | "US", now = new Date()): LabelQueueItem[] {
  const all: LabelQueueItem[] = [
    {
      articleId: "sample-mc-1",
      target: { symbol: "000660", name: "SK하이닉스", market: "KR" },
      title: "SK하이닉스, HBM4 공급 확대 협의 중",
      summary: "주요 고객사와 내년 물량을 두고 협의 중이라고 알려졌다.",
      publisher: "연합뉴스",
      publishedAt: ago(now, 95),
      url: "https://example.com/sample-1",
    },
    {
      articleId: "sample-mc-2",
      target: { symbol: "NVDA", name: "엔비디아", market: "US" },
      title: "Nvidia flags tighter supply of data center GPUs through next quarter",
      summary: "The company said demand continues to exceed supply for its newest accelerators.",
      publisher: "Reuters",
      publishedAt: ago(now, 140),
      url: "https://example.com/sample-2",
    },
    {
      articleId: "sample-mc-3",
      target: { symbol: null, name: "국내 시장 전체", market: "KR" },
      title: "한국은행 기준금리 동결, 연내 인하 시점은 열어 둬",
      summary: "금통위는 물가 둔화 속도를 더 지켜보겠다고 밝혔다.",
      publisher: "연합뉴스",
      publishedAt: ago(now, 300),
      url: "https://example.com/sample-3",
    },
    {
      articleId: "sample-mc-4",
      target: { symbol: "TSLA", name: "테슬라", market: "US" },
      title: "Tesla recalls vehicles over software fault",
      summary: "A over-the-air update is expected to resolve the issue, the filing says.",
      publisher: "SEC EDGAR",
      publishedAt: ago(now, 420),
      url: "https://example.com/sample-4",
    },
  ];
  return market ? all.filter((i) => i.target.market === market) : all;
}

export function sampleModelCheckLabels(now = new Date()): LabelEntry[] {
  return [
    {
      articleId: "sample-mc-0",
      target: { symbol: "005930", name: "삼성전자", market: "KR" },
      label: "POSITIVE",
      labeledAt: ago(now, 12),
      note: null,
      revision: 1,
      title: "삼성전자, 파운드리 대형 수주 소식",
      url: "https://example.com/sample-0",
    },
  ];
}

export function sampleModelCheckStatus(): ModelCheckStatus {
  return { labeledKr: 37, labeledUs: 12, targetPerMarket: 100, done: false };
}

function sampleScore(modelId: string, accuracy: number, withheld: number): ModelScore {
  const judged = 49;
  const scored = judged - withheld;
  const correct = Math.round(scored * accuracy);
  return {
    modelId,
    promptVersion: "v1",
    nLabeled: 49,
    nJudged: judged,
    nWithheld: withheld,
    withheldRate: withheld / judged,
    nScored: scored,
    correct,
    accuracy: correct / scored,
    confusion: [
      [14, 3, 2],
      [4, 11, 1],
      [3, 2, 4],
    ],
    classes: [
      { label: "POSITIVE", precision: 0.67, recall: 0.74, support: 19 },
      { label: "NEGATIVE", precision: 0.69, recall: 0.69, support: 16 },
      { label: "NEUTRAL", precision: 0.57, recall: 0.44, support: 9 },
    ],
    calibration: [
      { key: "0.5-0.6", n: 5, correct: 2, accuracy: 0.4 },
      { key: "0.6-0.7", n: 11, correct: 6, accuracy: 0.545 },
      { key: "0.7-0.8", n: 14, correct: 9, accuracy: 0.643 },
      { key: "0.8-0.9", n: 12, correct: 9, accuracy: 0.75 },
      { key: "0.9-1.0", n: 7, correct: 6, accuracy: 0.857 },
    ],
    byMarket: [
      { market: "KR", nLabeled: 37, nJudged: 37, nWithheld: withheld - 1, nScored: 37 - withheld + 1, accuracy: accuracy + 0.03 },
      { market: "US", nLabeled: 12, nJudged: 12, nWithheld: 1, nScored: 11, accuracy: accuracy - 0.1 },
    ],
  };
}

export function sampleModelCheckReport(): ModelCheckReport {
  return { nLabeled: 49, labels: ["POSITIVE", "NEGATIVE", "NEUTRAL"], models: [sampleScore("jev", 0.68, 4), sampleScore("ollama:qwen2.5-14b", 0.58, 7)] };
}

// ---- 자동매매(모의) 예시 ----

export function sampleTradingStatus(now = new Date()): TradingStatus {
  return {
    mode: "PAPER",
    heartbeatAt: ago(now, 0.2),
    heartbeatAgeSeconds: 12,
    engineAlive: true,
    killLevel: "NONE",
    killSwitchStopped: false,
    killSwitchSource: null,
    requestedKillLevel: "NONE",
    engineKillLevel: "NONE",
    killSwitchReason: null,
    rulesVersion: "rules-2026-11-15",
    rulesHash: "9f3a1c7be204",
    staleInputs: { quotes: false, judgments: false, indicators: true },
    tossConfigured: true,
    entriesDisabledReason: null,
    lastCycleAt: ago(now, 1),
    lastCycleSummary: "후보 14종목 검토, 진입 1건, 청산 0건, 거절 2건",
    alerts: [],
    selection: {
      scope: "INDEX_MEMBERS",
      at: ago(now, 1),
      markets: [
        { market: "KR", usable: true, reason: null, refreshedAt: ago(now, 60 * 30), memberCount: 200 },
        { market: "US", usable: true, reason: null, refreshedAt: ago(now, 60 * 30), memberCount: 503 },
      ],
      candidates: ["005930", "000660", "NVDA"],
      maxCandidates: 10,
      qualified: 9,
      passedMembership: 5,
      entered: 1,
      rejected: 8,
      notEvaluated: null,
      rejections: { not_index_member: 4, not_above_sma: 2, over_candidate_cap: 1, "limit:MAX_HOLDINGS": 1 },
      paths: [
        { id: "entry.judgment_sma", enabled: true, candidates: 2, entered: 0, rejected: 8, rejections: { not_index_member: 4, not_above_sma: 2, over_candidate_cap: 1, "limit:MAX_HOLDINGS": 1 }, scans: [] },
        {
          id: "entry.breakout",
          enabled: true,
          candidates: 1,
          entered: 1,
          rejected: 0,
          rejections: {},
          scans: [
            { market: "KR", barDate: now.toISOString().slice(0, 10), finished: true, total: 30, scanned: 30, hits: 3, rejections: { no_breakout: 21, volume_too_low: 4, not_above_sma: 1, not_enough_room: 1 }, finishedAt: ago(now, 60 * 5) },
            { market: "US", barDate: now.toISOString().slice(0, 10), finished: false, total: 30, scanned: 20, hits: 1, rejections: { no_breakout: 15, volume_too_low: 4 }, finishedAt: null },
          ],
        },
      ],
    },
  };
}

export function sampleTradingLimits(now = new Date()): TradingLimits {
  return {
    date: now.toISOString().slice(0, 10),
    ordersToday: 3,
    maxOrdersPerDay: 10,
    realizedPnlKrw: -42_000,
    dailyLossKrw: 150_000,
    holdings: 2,
    maxHoldings: 5,
    perSymbolMaxKrw: 1_000_000,
    buysHalted: false,
  };
}

export function sampleTradingPositions(now = new Date()): TradingPosition[] {
  return [
    { symbol: "005930", market: "KR", quantity: 12, avgCost: 74_200, lastPrice: 75_600, returnPct: 1.89, openedAt: ago(now, 60 * 26), entryRuleId: "entry.judgment_sma", protectiveOrderPrice: 71_500, exitPolicy: "FIXED", stopPrice: null, targetPrice: null, trailing: false, highestClose: null, maxHoldingTradingDays: null },
    { symbol: "NVDA", market: "US", quantity: 3, avgCost: 182.34, lastPrice: 179.9, returnPct: -1.34, openedAt: ago(now, 60 * 5), entryRuleId: "entry.breakout", protectiveOrderPrice: 171.2, exitPolicy: "LEVEL", stopPrice: 171.2, targetPrice: 201.5, trailing: true, highestClose: 188.4, maxHoldingTradingDays: 10 },
    { symbol: "000660", market: "KR", quantity: 4, avgCost: 198_000, lastPrice: 203_500, returnPct: 2.78, openedAt: ago(now, 60 * 30), entryRuleId: "entry.breakout", protectiveOrderPrice: 189_000, exitPolicy: "LEVEL", stopPrice: 189_000, targetPrice: 226_000, trailing: false, highestClose: 204_000, maxHoldingTradingDays: null },
  ];
}

export function sampleTradingOrders(now = new Date()): TradingOrder[] {
  const limits = sampleTradingLimits(now);
  return [
    {
      id: "ord-3",
      mode: "PAPER",
      status: "FILLED",
      kind: "ENTRY",
      ruleId: "entry-breakout",
      symbol: "NVDA",
      market: "US",
      side: "BUY",
      quantity: 3,
      limitPrice: 182.5,
      createdAt: ago(now, 60 * 5),
      reason: "20일 고점 돌파, 거래량 1.8배",
      inputValues: { close: "182.34", high20: "181.90", volumeRatio: "1.8" },
      judgmentIds: [],
      limits,
      fillPrice: 182.34,
      optimisticFill: true,
    },
    {
      id: "ord-2",
      mode: "PAPER",
      status: "SUBMITTED",
      kind: "PROTECTIVE",
      ruleId: "protective-stop",
      symbol: "005930",
      market: "KR",
      side: "SELL",
      quantity: 12,
      limitPrice: 71_500,
      createdAt: ago(now, 60 * 26),
      reason: "진입 직후 보호 주문 걸기",
      inputValues: { avgCost: "74200", stopPct: "3.6" },
      judgmentIds: [],
      limits,
      fillPrice: null,
      optimisticFill: null,
    },
    {
      id: "ord-1",
      mode: "PAPER",
      status: "FILLED",
      kind: "ENTRY",
      ruleId: "entry-positive-judgment",
      symbol: "005930",
      market: "KR",
      side: "BUY",
      quantity: 12,
      limitPrice: 74_300,
      createdAt: ago(now, 60 * 26 + 1),
      reason: "호재 판정 확률 0.82, 기준값 0.6 이상",
      inputValues: { probability: "0.82", threshold: "0.6", lastPrice: "74200" },
      judgmentIds: ["jdg-8c21", "jdg-8c22"],
      limits,
      fillPrice: 74_200,
      optimisticFill: true,
    },
  ];
}

export function sampleClosedTrades(now = new Date()): ClosedTrade[] {
  return [
    { symbol: "000660", market: "KR", quantity: 5, entryPrice: 198_000, exitPrice: 203_500, entryAt: ago(now, 60 * 24 * 3), exitAt: ago(now, 60 * 24 * 2), entryRuleId: "entry-positive-judgment", exitRuleId: "exit-take-profit", netPnlKrw: 26_100 },
    { symbol: "AAPL", market: "US", quantity: 4, entryPrice: 231.1, exitPrice: 226.4, entryAt: ago(now, 60 * 24 * 5), exitAt: ago(now, 60 * 24 * 4), entryRuleId: "entry-breakout", exitRuleId: "protective-stop", netPnlKrw: -27_800 },
  ];
}

export function sampleGoLiveGate(): GoLiveGate {
  return {
    allMet: false,
    criteria: [
      { id: "paper_days", title: "모의 운용 기간", current: 9, target: 60, unit: "일", met: false, note: "첫 주문부터 오늘까지의 날수" },
      { id: "paper_closed_trades", title: "청산한 거래 수", current: 2, target: 100, unit: "건", met: false, note: "표본이 적으면 손익을 믿지 않는다" },
      { id: "paper_net_pnl", title: "비용을 뺀 모의 순손익", current: -1_700, target: 0, unit: "원", met: false, note: "0원을 넘어야 한다" },
      { id: "orders_without_record", title: "규칙·입력 기록이 빈 주문", current: 0, target: 0, unit: "건", met: true, note: "모든 주문에 규칙 ID와 입력 스냅샷이 있어야 한다" },
      { id: "kill_switch_drill", title: "비상 정지 훈련", current: null, target: null, unit: "manual", met: false, note: "정지 파일과 화면 정지를 각각 한 번씩 확인한다. 사람이 직접 확인하는 항목" },
    ],
  };
}

function seoulDayAgo(now: Date, days: number): string {
  return new Date(now.getTime() + 9 * 3600_000 - days * 24 * 3600_000).toISOString().slice(0, 10);
}

function sampleKindScore(kind: SignalKindScore["kind"], ruleId: string, gate: boolean, v: { n: number; mean: number; lo: number; hi: number; a: number; b: number; blocked: number }): SignalKindScore {
  return {
    kind,
    ruleId,
    marketTrendGate: gate,
    signals: v.n,
    days: Math.round(v.n * 0.55),
    meanExcessOverMembersPct: v.n > 0 ? v.mean : null,
    ci95LowerPct: v.n > 0 ? v.lo : null,
    ci95UpperPct: v.n > 0 ? v.hi : null,
    firstHalfMeanPct: v.n > 0 ? v.a : null,
    secondHalfMeanPct: v.n > 0 ? v.b : null,
    minSignals: 300,
    passed: v.n >= 300 && v.mean > 0 && v.lo > 0 && v.a > 0 && v.b > 0,
    detected: Math.round(v.n * 1.3) + v.blocked,
    overlapping: Math.round(v.n * 0.05),
    notEntered: { not_enough_room: Math.round(v.n * 0.15) },
    notEnteredTotal: Math.round(v.n * 0.15),
    trendGateBlocked: gate ? { market_trend_down: v.blocked } : {},
    trendGateBlockedTotal: gate ? v.blocked : 0,
    unfinished: gate ? 0 : 4,
    unscored: 0,
    exitRules: { "exit.level_stop": Math.round(v.n * 0.4), "exit.level_target": Math.round(v.n * 0.25), "exit.max_holding": Math.round(v.n * 0.35) },
    scored: [],
    scoredTruncated: false,
  };
}

/** 예시 숫자다. 실제 측정 결과가 아니다. */
export function sampleSignalScores(now = new Date()): SignalScoreRun {
  return {
    ranAt: ago(now, 90),
    ruleSetVersion: "rules-2026-11-15",
    from: seoulDayAgo(now, 730),
    to: seoulDayAgo(now, 0),
    targets: 200,
    kinds: [
      sampleKindScore("BREAKOUT", "entry.breakout", false, { n: 412, mean: -0.42, lo: -1.3, hi: 0.46, a: 0.12, b: -0.95, blocked: 0 }),
      sampleKindScore("BREAKOUT", "entry.breakout", true, { n: 351, mean: -0.2, lo: -1.21, hi: 0.81, a: -0.05, b: -0.36, blocked: 88 }),
      sampleKindScore("PULLBACK", "entry.pullback", false, { n: 140, mean: 0.38, lo: -1.4, hi: 2.16, a: 0.51, b: 0.24, blocked: 0 }),
      sampleKindScore("PULLBACK", "entry.pullback", true, { n: 121, mean: 0.55, lo: -1.32, hi: 2.42, a: 0.8, b: 0.3, blocked: 19 }),
      sampleKindScore("REBOUND", "entry.rebound", false, { n: 3300, mean: -0.29, lo: -0.54, hi: -0.04, a: -0.22, b: -0.36, blocked: 0 }),
      sampleKindScore("REBOUND", "entry.rebound", true, { n: 2400, mean: -0.48, lo: -0.77, hi: -0.19, a: -0.51, b: -0.45, blocked: 4100 }),
    ],
    indexBars: { KR: 580, US: 600 },
    indexErrors: {},
    note: "PRICE-ONLY signal scoring (sample data).",
  };
}

function sampleWindows(now: Date, count: number, base: number, swing: number): RollingWindow[] {
  return Array.from({ length: count }, (_, i) => {
    const netPnlKrw = Math.round(base + swing * Math.sin(i / 6) + (swing / 3) * Math.cos(i * 1.7));
    const start = 730 - i * 7;
    return { from: seoulDayAgo(now, start), to: seoulDayAgo(now, start - 119), tradeCount: 30 + (i % 9), netPnlKrw, maxDrawdownKrw: 90_000 + ((i * 7919) % 70_000), winRate: 0.4 + (i % 5) * 0.01 };
  });
}

/** 예시 숫자다. 실제 측정 결과가 아니다. */
export function sampleRollingBacktest(now = new Date()): RollingBacktestRun {
  const off = sampleWindows(now, 80, -30_000, 60_000);
  const on = sampleWindows(now, 80, -5_000, 40_000);
  const positives = (ws: RollingWindow[]) => ws.filter((w) => w.netPnlKrw > 0).length;
  return {
    ranAt: ago(now, 80),
    ruleSetVersion: "rules-2026-11-15",
    from: seoulDayAgo(now, 730),
    to: seoulDayAgo(now, 0),
    entryPaths: ["entry.breakout"],
    exitByPath: { "entry.breakout": "LEVEL" },
    chartFilter: false,
    windowDays: 120,
    stepTradingDays: 5,
    runs: [
      { marketTrendGate: false, windowCount: off.length, positiveWindows: positives(off), medianNetPnlKrw: -31_200, medianMaxDrawdownKrw: 152_000, drawdownLimitKrw: 150_000, medianPositive: false, mostlyPositive: false, drawdownWithinLimit: false, passed: false, windows: off },
      { marketTrendGate: true, windowCount: on.length, positiveWindows: positives(on), medianNetPnlKrw: -4_800, medianMaxDrawdownKrw: 128_000, drawdownLimitKrw: 150_000, medianPositive: false, mostlyPositive: false, drawdownWithinLimit: true, passed: false, windows: on },
    ],
    indexBars: { KR: 580, US: 600 },
    indexErrors: {},
    note: "PRICE-ONLY rolling backtest (sample data). Windows overlap, so this is not a statistical test.",
  };
}

export function sampleBacktest(now = new Date()): BacktestSummary {
  const curve = [0, 12_000, 8_000, 31_000, 22_000, 47_000, 39_000, 64_000].map((pnlKrw, i) => ({ at: ago(now, 60 * 24 * (80 - i * 10)), pnlKrw }));
  return {
    ranAt: ago(now, 30),
    ruleSetVersion: "rules-2026-11-15",
    from: seoulDayAgo(now, 120),
    to: seoulDayAgo(now, 1),
    tradeCount: 18,
    netPnlKrw: 64_000,
    maxDrawdownKrw: -23_000,
    winRate: 0.5556,
    byEntryRule: [{ ruleId: "entry-breakout", trades: 18, wins: 10, netPnlKrw: 64_000 }],
    byExitRule: [
      { ruleId: "exit-take-profit", trades: 9, wins: 9, netPnlKrw: 120_000 },
      { ruleId: "protective-stop", trades: 9, wins: 1, netPnlKrw: -56_000 },
    ],
    optimistic: true,
    priceOnly: true,
    note: "가격만 쓴 백테스트입니다. 판정에 기댄 규칙은 돌리지 않았습니다. 모의 체결은 실제보다 낙관적입니다.",
    ordersSubmitted: 36,
    refusals: { "한도 초과": 4 },
    trades: sampleClosedTrades(now),
    equityCurve: curve,
    entryPaths: ["entry.breakout"],
    exitPolicy: "FIXED",
    exitByPath: { "entry.breakout": "FIXED" },
  };
}

// ---- 에이전트 팀 (ADR-0021). 기사·판정·묶음·메시지·주문이 서로 ID로 이어진 예시 한 벌 ----

const SAMPLE_LLM = "ollama:qwen3:30b";
const AID = {
  article1: "a0000000-0000-4000-8000-000000000001",
  article2: "a0000000-0000-4000-8000-000000000002",
  article3: "a0000000-0000-4000-8000-000000000003",
  judgment1: "b0000000-0000-4000-8000-000000000001",
  cluster1: "c0000000-0000-4000-8000-000000000001",
  cluster2: "c0000000-0000-4000-8000-000000000002",
  disclosure1: "d0000000-0000-4000-8000-000000000001",
  mood1: "d0000000-0000-4000-8000-000000000002",
  opinion1: "d0000000-0000-4000-8000-000000000003",
  opinion2: "d0000000-0000-4000-8000-000000000004",
  disclosure2: "d0000000-0000-4000-8000-000000000005",
  // 협의(ADR-0022) 세 벌: 반박·되묻기를 거친 것, 초안을 그대로 옮긴 것, 최종 없이 닫힌 것
  cluster3: "c0000000-0000-4000-8000-000000000003",
  cluster4: "c0000000-0000-4000-8000-000000000004",
  cluster5: "c0000000-0000-4000-8000-000000000005",
  article4: "a0000000-0000-4000-8000-000000000004",
  judgment4: "b0000000-0000-4000-8000-000000000004",
  delib1: "e0000000-0000-4000-8000-000000000001",
  delib2: "e0000000-0000-4000-8000-000000000002",
  delib3: "e0000000-0000-4000-8000-000000000003",
  oneShot1: "d0000000-0000-4000-8000-000000000011",
  draft1: "d0000000-0000-4000-8000-000000000012",
  review1: "d0000000-0000-4000-8000-000000000013",
  final1: "d0000000-0000-4000-8000-000000000014",
  draft2: "d0000000-0000-4000-8000-000000000021",
  review2: "d0000000-0000-4000-8000-000000000022",
  final2: "d0000000-0000-4000-8000-000000000023",
  oneShot3: "d0000000-0000-4000-8000-000000000031",
  draft3: "d0000000-0000-4000-8000-000000000032",
  review3: "d0000000-0000-4000-8000-000000000033",
};

/** 표본 메시지 ID(테스트가 특정 메시지의 흐름을 고를 때 쓴다). */
export const SAMPLE_AGENT_IDS = AID;

function sampleAgentMessageList(now: Date): AgentMessage[] {
  const base = {
    market: "KR" as const,
    ruleVersion: null,
    sessionDate: null,
    subjectArticleId: null,
    triggerClusterId: null,
    threshold: 0.6,
    late: false,
    triggerKind: "EVENT",
    deliberationId: null as string | null,
    step: null as DeliberationStep | null,
    copiedFromDraft: false,
  };
  const hanwha = { ...base, modelId: SAMPLE_LLM, symbol: "012450", name: "한화에어로스페이스", triggerClusterId: AID.cluster3 };
  const kia = { ...base, modelId: SAMPLE_LLM, symbol: "000270", name: "기아", triggerClusterId: AID.cluster4 };
  const ecopro = { ...base, modelId: SAMPLE_LLM, symbol: "247540", name: "에코프로비엠", triggerClusterId: AID.cluster5 };
  return [
    {
      ...hanwha,
      id: AID.final1,
      agent: "TRADE_OPINION",
      promptVersion: "opinion-v3",
      deliberationId: AID.delib1,
      step: "FINAL",
      label: "buy",
      probability: 0.74,
      withheld: false,
      reasons: ["수주 호재는 그대로지만 60일 수익률이 이미 커서 확률을 낮춤", "분위기 반대는 하루치라 매수 방향은 유지"],
      details: { action: "buy", probability: 0.74, basis: { news: true, disclosure: false, chart: true, mood: true, holding: false }, reasons: [] },
      latencyMs: 3870,
      createdAt: ago(now, 6),
    },
    {
      ...hanwha,
      id: AID.review1,
      agent: "OPINION_REVIEW",
      promptVersion: "review-v1",
      deliberationId: AID.delib1,
      step: "REVIEW",
      label: "challenge",
      probability: 0.71,
      withheld: false,
      reasons: ["시장 분위기가 위험 회피인데 매수 의견", "종가가 20일선보다 12% 위, 직전 고점과 가까움"],
      details: { challenges: ["MOOD_AGAINST", "CHART_EXTENDED"], requests: ["LONGER_CHART"], probabilityAdjustment: -0.1, reasons: [] },
      latencyMs: 3120,
      createdAt: ago(now, 7),
    },
    {
      ...hanwha,
      id: AID.draft1,
      agent: "TRADE_OPINION",
      promptVersion: "opinion-v3",
      deliberationId: AID.delib1,
      step: "DRAFT",
      label: "buy",
      probability: 0.81,
      withheld: false,
      reasons: ["대규모 수출 계약 호재 판정", "종가가 20일선 위에서 거래량 증가"],
      details: { action: "buy", probability: 0.81, basis: { news: true, disclosure: false, chart: true, mood: false, holding: false }, reasons: [] },
      latencyMs: 2960,
      createdAt: ago(now, 8),
    },
    {
      ...hanwha,
      id: AID.oneShot1,
      agent: "TRADE_OPINION",
      promptVersion: "opinion-v2",
      label: "buy",
      probability: 0.83,
      withheld: false,
      reasons: ["수출 계약 호재 판정과 차트 추세가 같은 방향"],
      details: { action: "buy", probability: 0.83, basis: ["news", "chart"] },
      latencyMs: 2710,
      createdAt: ago(now, 8),
    },
    {
      ...kia,
      id: AID.final2,
      agent: "TRADE_OPINION",
      promptVersion: "opinion-v3",
      deliberationId: AID.delib2,
      step: "FINAL",
      copiedFromDraft: true,
      label: "buy",
      probability: 0.78,
      withheld: false,
      reasons: ["자사주 소각 공시와 호재 판정이 같은 방향", "분위기 위험 선호"],
      details: { action: "buy", probability: 0.78, basis: { news: true, disclosure: true, chart: false, mood: true, holding: false }, reasons: [] },
      latencyMs: null,
      createdAt: ago(now, 22),
    },
    {
      ...kia,
      id: AID.review2,
      agent: "OPINION_REVIEW",
      promptVersion: "review-v1",
      deliberationId: AID.delib2,
      step: "REVIEW",
      label: "none",
      probability: 0.78,
      withheld: false,
      reasons: ["근거 셋이 같은 방향이고 차트·분위기와 어긋나지 않음"],
      details: { challenges: ["NONE"], requests: [], probabilityAdjustment: 0, reasons: [] },
      latencyMs: 2840,
      createdAt: ago(now, 22),
    },
    {
      ...kia,
      id: AID.draft2,
      agent: "TRADE_OPINION",
      promptVersion: "opinion-v3",
      deliberationId: AID.delib2,
      step: "DRAFT",
      label: "buy",
      probability: 0.78,
      withheld: false,
      reasons: ["자사주 소각 공시와 호재 판정이 같은 방향", "분위기 위험 선호"],
      details: { action: "buy", probability: 0.78, basis: { news: true, disclosure: true, chart: false, mood: true, holding: false }, reasons: [] },
      latencyMs: 3010,
      createdAt: ago(now, 23),
    },
    {
      ...ecopro,
      id: AID.review3,
      agent: "OPINION_REVIEW",
      promptVersion: "review-v1",
      deliberationId: AID.delib3,
      step: "REVIEW",
      label: "challenge",
      probability: 0.62,
      withheld: false,
      reasons: ["악재 근거가 판정 하나뿐", "같은 날 공시 판정이 아직 없음"],
      details: { challenges: ["THIN_EVIDENCE"], requests: ["DISCLOSURE_CHECK"], probabilityAdjustment: -0.1, reasons: [] },
      latencyMs: 2650,
      createdAt: ago(now, 27),
    },
    {
      ...ecopro,
      id: AID.draft3,
      agent: "TRADE_OPINION",
      promptVersion: "opinion-v3",
      deliberationId: AID.delib3,
      step: "DRAFT",
      label: "sell",
      probability: 0.72,
      withheld: false,
      reasons: ["양극재 단가 하락 악재 판정", "보유 중 손실이 커지는 중"],
      details: { action: "sell", probability: 0.72, basis: { news: true, disclosure: false, chart: false, mood: false, holding: true }, reasons: [] },
      latencyMs: 2790,
      createdAt: ago(now, 28),
    },
    {
      ...ecopro,
      id: AID.oneShot3,
      agent: "TRADE_OPINION",
      promptVersion: "opinion-v2",
      label: "sell",
      probability: 0.7,
      withheld: false,
      reasons: ["악재 판정, 보유 손실 확대"],
      details: { action: "sell", probability: 0.7, basis: ["news", "holding"] },
      latencyMs: 2480,
      createdAt: ago(now, 28),
    },
    {
      ...base,
      id: AID.opinion1,
      agent: "TRADE_OPINION",
      modelId: SAMPLE_LLM,
      promptVersion: "opinion-v1",
      symbol: "005930",
      name: "삼성전자",
      triggerClusterId: AID.cluster1,
      label: "buy",
      probability: 0.84,
      withheld: false,
      reasons: ["호재 판정과 공급 계약 공시가 같은 방향", "종가가 20일선 위, 분위기 중립"],
      details: { action: "buy", probability: 0.84, basis: ["news", "disclosure", "chart"] },
      latencyMs: 2140,
      createdAt: ago(now, 32),
    },
    {
      ...base,
      id: AID.disclosure1,
      agent: "DISCLOSURE",
      modelId: SAMPLE_LLM,
      promptVersion: "disclosure-v1",
      symbol: "005930",
      name: "삼성전자",
      subjectArticleId: AID.article2,
      label: "positive",
      probability: 0.81,
      withheld: false,
      reasons: ["단일판매·공급계약 체결, 최근 매출 대비 규모가 큼"],
      details: { impact: "positive", probability: 0.81, category: "contract", materiality: "high" },
      latencyMs: 1630,
      createdAt: ago(now, 41),
    },
    {
      ...base,
      id: AID.opinion2,
      agent: "TRADE_OPINION",
      modelId: SAMPLE_LLM,
      promptVersion: "opinion-v1",
      symbol: "000660",
      name: "SK하이닉스",
      triggerClusterId: AID.cluster2,
      label: "hold",
      probability: 0.52,
      withheld: true,
      reasons: ["판정은 호재지만 저항선까지 거리가 짧음"],
      details: { action: "hold", probability: 0.52, basis: ["news", "chart"] },
      latencyMs: 2410,
      createdAt: ago(now, 75),
    },
    {
      ...base,
      id: AID.disclosure2,
      agent: "DISCLOSURE",
      modelId: SAMPLE_LLM,
      promptVersion: "disclosure-v1",
      symbol: "035420",
      name: "NAVER",
      subjectArticleId: AID.article3,
      label: "neutral",
      probability: 0.73,
      withheld: false,
      reasons: ["정기 임원 지분 변동 보고"],
      details: { impact: "neutral", probability: 0.73, category: "ownership_change", materiality: "low" },
      latencyMs: 1290,
      createdAt: ago(now, 130),
    },
    {
      ...base,
      id: AID.mood1,
      agent: "MARKET_MOOD",
      modelId: SAMPLE_LLM,
      promptVersion: "mood-v1",
      ruleVersion: "mood-score-v1",
      symbol: null,
      name: null,
      sessionDate: new Date(now.getTime() + 9 * 3600_000).toISOString().slice(0, 10),
      label: "neutral",
      probability: 0.64,
      withheld: false,
      reasons: ["밤사이 나스닥 소폭 상승, 원/달러 상승이 상쇄"],
      details: {
        state: "neutral",
        probability: 0.64,
        numericScore: 0.12,
        numericState: "neutral",
        llmState: "risk_on",
        combinedScore: 0.21,
        llm: { direction: "risk_on", probability: 0.58, drivers: ["rates", "fx"] },
      },
      triggerKind: "SCHEDULE",
      latencyMs: 3020,
      createdAt: ago(now, 60 * 9),
    },
  ];
}

export function sampleAgentMessages(agent?: AgentKind, now = new Date()): AgentMessage[] {
  const list = sampleAgentMessageList(now);
  return agent ? list.filter((m) => m.agent === agent) : list;
}

export function sampleAgentSummary(sinceHours = 24, now = new Date()): AgentSummary {
  return {
    since: ago(now, sinceHours * 60),
    llmModelId: SAMPLE_LLM,
    llmEnabled: true,
    agents: [
      { agent: "DISCLOSURE", messages: 18, withheld: 3, late: 1, withheldRate: 0.1667, latencyP50Ms: 1520, latencyP95Ms: 3880, rejected: 0, rejectedRate: 0 },
      { agent: "MARKET_MOOD", messages: 2, withheld: 0, late: 0, withheldRate: 0, latencyP50Ms: 2950, latencyP95Ms: 3020, rejected: 0, rejectedRate: 0 },
      { agent: "TRADE_OPINION", messages: 23, withheld: 9, late: 2, withheldRate: 0.3913, latencyP50Ms: 2180, latencyP95Ms: 6400, rejected: 2, rejectedRate: 0.08 },
      { agent: "OPINION_REVIEW", messages: 11, withheld: 0, late: 0, withheldRate: 0, latencyP50Ms: 2870, latencyP95Ms: 4310, rejected: 0, rejectedRate: 0 },
    ],
    rejections: [
      { agent: "TRADE_OPINION", reason: "schema_invalid", count: 1 },
      { agent: "TRADE_OPINION", reason: "timeout", count: 1 },
    ],
    opinionQueue: {
      at: ago(now, 1),
      enabled: true,
      queued: 2,
      running: 1,
      waitingCooldown: 3,
      deferred: 0,
      skippedLate: 1,
      droppedQueueFull: 0,
      givenUp: 0,
      notEligible: { judgment_neutral: 14, judgment_withheld: 6 },
      lastFailure: null,
      opinionsSinceStart: 23,
    },
    alerts: ["매매 의견의 버린 출력이 8.0%로 5%를 넘었습니다"],
  };
}

export function sampleAgentFlow(id: string, now = new Date()): AgentFlow {
  const list = sampleAgentMessageList(now);
  const byId = (x: string) => list.find((m) => m.id === x)!;
  const message = list.find((m) => m.id === id) ?? byId(AID.opinion1);
  const article1 = { id: AID.article1, title: "삼성전자, 북미 고객사와 HBM 공급 협상 막바지", url: "https://example.com/news/1", sourceType: "KIS_NEWS_KR", publisher: "예시 통신", publishedAt: ago(now, 58) };
  const article2 = { id: AID.article2, title: "[삼성전자] 단일판매ㆍ공급계약체결", url: "https://example.com/dart/2", sourceType: "DART", publisher: "DART", publishedAt: ago(now, 45) };
  const empty = { inputs: [], upstream: [], downstream: [], articles: [], judgments: [], clusters: [], indicators: [], orders: [], ordersScanned: 4, deliberation: null };
  const deliberations: DeliberationFlow[] = [
    {
      id: AID.delib1,
      complete: true,
      steps: [byId(AID.draft1), byId(AID.review1), byId(AID.final1)],
      followUp: {
        request: "LONGER_CHART",
        status: "done",
        skipped: [],
        chart60: { asOfBar: "2026-11-24", bars: 60, return60dPct: 38.4, smaGapPct60: 17.2, fromHigh60Pct: -2.1, fromLow60Pct: 41.5 },
      },
      oneShot: byId(AID.oneShot1),
    },
    { id: AID.delib2, complete: true, steps: [byId(AID.draft2), byId(AID.review2), byId(AID.final2)], followUp: null, oneShot: null },
    { id: AID.delib3, complete: false, steps: [byId(AID.draft3), byId(AID.review3)], followUp: null, oneShot: byId(AID.oneShot3) },
  ];
  const deliberation = deliberations.find((d) => d.id === message.deliberationId || d.oneShot?.id === message.id) ?? null;
  if (deliberation) {
    // 협의의 단계(또는 같은 묶음의 한 번짜리 의견)를 고르면 그 협의 전체와 사건 묶음·판정·분위기를 함께 낸다.
    const article4 = { id: AID.article4, title: `${message.name} 관련 사건 묶음의 첫 기사 (예시)`, url: "https://example.com/news/4", sourceType: "KIS_NEWS_KR", publisher: "예시 통신", publishedAt: ago(now, 40) };
    const cluster = { id: message.triggerClusterId ?? AID.cluster3, kind: "NEWS" as const, market: "KR" as const, symbol: message.symbol, firstArticleId: AID.article4, firstPublishedAt: ago(now, 40), articleCount: 2, algorithmVersion: "cluster-v1", trigger: true };
    const positive = message.label !== "sell";
    return {
      ...empty,
      message,
      inputs: [
        { kind: "TRIGGER_CLUSTER", ref: cluster.id },
        { kind: "JUDGMENT", ref: AID.judgment4 },
        { kind: "MESSAGE", ref: AID.mood1 },
      ],
      upstream: [byId(AID.mood1)],
      articles: [article4],
      clusters: [cluster],
      judgments: [
        {
          id: AID.judgment4,
          articleId: AID.article4,
          modelId: "jev",
          promptVersion: "impact-v3",
          verdict: positive ? "POSITIVE" : "NEGATIVE",
          label: positive ? "호재" : "악재",
          probability: 0.84,
          withheld: false,
          late: false,
          reason: positive ? "대규모 계약으로 매출 증가 기대" : "제품 단가 하락으로 이익 감소 우려",
          judgedAt: ago(now, 36),
        },
      ],
      deliberation,
    };
  }
  const order = {
    id: "ord-sample-1",
    mode: "PAPER",
    status: "FILLED",
    ruleId: "entry.opinion",
    side: "BUY",
    symbol: "005930",
    market: "KR" as const,
    quantity: 4,
    limitPrice: 61200,
    fillPrice: 61200,
    createdAt: ago(now, 31),
    agentMessageIds: [AID.opinion1, AID.mood1],
  };
  switch (message.id) {
    case AID.disclosure1:
      return {
        ...empty,
        message,
        inputs: [
          { kind: "ARTICLE", ref: AID.article2 },
          { kind: "CLUSTER", ref: "c0000000-0000-4000-8000-000000000009" },
        ],
        downstream: [byId(AID.opinion1)],
        articles: [article2],
        orders: [order],
      };
    case AID.mood1:
      return {
        ...empty,
        message,
        inputs: [
          { kind: "INDICATOR", ref: `NASDAQ@${ago(now, 60 * 10)}` },
          { kind: "INDICATOR", ref: `KOSPI200_NIGHT@${ago(now, 60 * 9 + 20)}` },
        ],
        downstream: [byId(AID.opinion1)],
        indicators: [
          { id: "NASDAQ", observedAt: ago(now, 60 * 10) },
          { id: "KOSPI200_NIGHT", observedAt: ago(now, 60 * 9 + 20) },
          { id: "VIX", observedAt: ago(now, 60 * 10) },
          { id: "USDKRW", observedAt: ago(now, 60 * 9 + 5) },
        ],
        orders: [order],
      };
    case AID.opinion1:
      return {
        ...empty,
        message,
        inputs: [
          { kind: "TRIGGER_CLUSTER", ref: AID.cluster1 },
          { kind: "JUDGMENT", ref: AID.judgment1 },
          { kind: "MESSAGE", ref: AID.disclosure1 },
          { kind: "MESSAGE", ref: AID.mood1 },
        ],
        upstream: [byId(AID.mood1), byId(AID.disclosure1)],
        articles: [article1, article2],
        judgments: [
          {
            id: AID.judgment1,
            articleId: AID.article1,
            modelId: "jev",
            promptVersion: "impact-v3",
            verdict: "POSITIVE",
            label: "호재",
            probability: 0.86,
            withheld: false,
            late: false,
            reason: "대형 고객사 공급 확대 기대",
            judgedAt: ago(now, 55),
          },
        ],
        clusters: [
          { id: AID.cluster1, kind: "NEWS", market: "KR", symbol: "005930", firstArticleId: AID.article1, firstPublishedAt: ago(now, 58), articleCount: 3, algorithmVersion: "cluster-v1", trigger: true },
        ],
        orders: [order],
      };
    default:
      return { ...empty, message };
  }
}

export function sampleAgentAccuracy(now = new Date()): AgentAccuracy {
  return {
    rows: [
      { agent: "DISCLOSURE", variant: "main", modelId: SAMPLE_LLM, promptVersion: "disclosure-v1", horizonDays: 1, judged: 31, hits: 18, hitRate: 0.5806, withheld: 5, late: 2, meanExcess: 0.0031 },
      { agent: "DISCLOSURE", variant: "main", modelId: SAMPLE_LLM, promptVersion: "disclosure-v1", horizonDays: 5, judged: 24, hits: 13, hitRate: 0.5417, withheld: 4, late: 2, meanExcess: 0.0058 },
      { agent: "MARKET_MOOD", variant: "combined", modelId: SAMPLE_LLM, promptVersion: "mood-v1", horizonDays: 1, judged: 14, hits: 8, hitRate: 0.5714, withheld: 1, late: 0, meanExcess: null },
      { agent: "MARKET_MOOD", variant: "numeric", modelId: SAMPLE_LLM, promptVersion: "mood-v1", horizonDays: 1, judged: 15, hits: 8, hitRate: 0.5333, withheld: 0, late: 0, meanExcess: null },
      { agent: "MARKET_MOOD", variant: "llm", modelId: SAMPLE_LLM, promptVersion: "mood-v1", horizonDays: 1, judged: 13, hits: 7, hitRate: 0.5385, withheld: 2, late: 0, meanExcess: null },
      { agent: "TRADE_OPINION", variant: "main", modelId: SAMPLE_LLM, promptVersion: "opinion-v1", horizonDays: 5, judged: 41, hits: 22, hitRate: 0.5366, withheld: 17, late: 3, meanExcess: 0.0042 },
      { agent: "TRADE_OPINION", variant: "main", modelId: SAMPLE_LLM, promptVersion: "opinion-v3", horizonDays: 5, judged: 9, hits: 6, hitRate: 0.6667, withheld: 2, late: 0, meanExcess: 0.0051 },
      { agent: "TRADE_OPINION", variant: "draft", modelId: SAMPLE_LLM, promptVersion: "opinion-v3", horizonDays: 5, judged: 10, hits: 5, hitRate: 0.5, withheld: 1, late: 0, meanExcess: 0.0023 },
    ],
    moodBaseline: [
      { market: "KR", days: 8, upDays: 5, upRate: 0.625 },
      { market: "US", days: 7, upDays: 4, upRate: 0.5714 },
    ],
    comparisonSince: ago(now, 60 * 24 * 12),
    independent: [
      { path: "judgment", label: "positive", n: 112, hitRate: 0.5625, meanExcess: 0.0071, meanNetExcess: 0.0041, ci95LowerNetExcess: -0.0022, symbols: 38, days: 9 },
      { path: "opinion", label: "buy", n: 19, hitRate: 0.5789, meanExcess: 0.0063, meanNetExcess: 0.0033, ci95LowerNetExcess: -0.0081, symbols: 11, days: 8 },
      { path: "judgment", label: "negative", n: 47, hitRate: 0.5106, meanExcess: -0.0012, meanNetExcess: null, ci95LowerNetExcess: null, symbols: 21, days: 9 },
      { path: "opinion", label: "sell", n: 6, hitRate: 0.5, meanExcess: -0.0008, meanNetExcess: null, ci95LowerNetExcess: null, symbols: 5, days: 5 },
    ],
    sameEvent: [
      { judgment: "positive", opinion: "buy", pairs: 17, judgmentScored: 15, judgmentHits: 9, opinionScored: 15, opinionHits: 9 },
      { judgment: "positive", opinion: "hold", pairs: 12, judgmentScored: 10, judgmentHits: 5, opinionScored: 10, opinionHits: 4 },
      { judgment: "negative", opinion: "sell", pairs: 4, judgmentScored: 4, judgmentHits: 2, opinionScored: 4, opinionHits: 2 },
      { judgment: "negative", opinion: "hold", pairs: 5, judgmentScored: 5, judgmentHits: 3, opinionScored: 5, opinionHits: 2 },
      { judgment: "withheld", opinion: "hold", pairs: 6, judgmentScored: 0, judgmentHits: 0, opinionScored: 6, opinionHits: 3 },
      { judgment: "none", opinion: "buy", pairs: 2, judgmentScored: 0, judgmentHits: 0, opinionScored: 2, opinionHits: 1 },
    ],
    notes: [
      "판정은 기사 발행 시각의 가격으로, 의견은 의견 시각의 가격으로 잽니다. 같은 사건에서 판정이 더 유리한 가격에 채점됩니다.",
      "비용 가정(왕복): 국내 0.3%, 미국 0.5%. 비용을 뺀 평균과 95% 신뢰구간 하한은 매수 쪽(호재·buy)에만 냅니다.",
      "미국 분위기는 전날 종가에서 그날 종가까지 잽니다(장 시작 갭 포함).",
    ],
    deliberation: {
      rows: [
        pair("all", "all", 9, 5, 6, 2, 1),
        pair("review", "challenged", 6, 3, 4, 2, 1),
        pair("review", "unchallenged", 3, 2, 2, 0, 0),
        pair("challenge", "CHART_EXTENDED", 4, 2, 3, 2, 1),
        pair("challenge", "MOOD_AGAINST", 3, 1, 2, 1, 0),
        pair("challenge", "THIN_EVIDENCE", 2, 1, 1, 0, 0),
        pair("followUp", "LONGER_CHART", 3, 1, 2, 1, 0),
        pair("followUp", "DISCLOSURE_CHECK", 2, 1, 1, 1, 1),
      ],
      review: { challengedN: 6, challengeRight: 3, challengeRightRate: 0.5, unchallengedN: 3, noChallengeRight: 2, noChallengeRightRate: 0.6667 },
      notes: [
        "최종 없이 닫힌 협의는 짝이 없어 이 표에 들어가지 않습니다.",
        "반박 없이 초안을 옮긴 최종은 초안과 같으므로 반박 없음 줄에서는 최종이 나아질 수 없습니다.",
        "1단계(그림자) 동안 엔진은 opinion-v2 한 번짜리 의견을 씁니다. 통과 기준 2b는 opinion-v3 최종 의견만 셉니다.",
      ],
    },
  };
}

function pair(group: DeliberationPairRow["group"], key: string, n: number, draftHits: number, finalHits: number, finalBetter: number, finalWorse: number): DeliberationPairRow {
  const rate = (x: number) => (n === 0 ? null : Number((x / n).toFixed(4)));
  return { group, key, n, draftHits, finalHits, draftHitRate: rate(draftHits), finalHitRate: rate(finalHits), finalBetter, finalWorse, finalBetterRate: rate(finalBetter) };
}
