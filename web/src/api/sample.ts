// 서버가 꺼져 있을 때 화면을 채우는 예시 데이터. 숫자와 기사는 승인된 시안의 예시 값이다.
// 실제 데이터가 아니므로 이 데이터를 쓰는 화면에는 항상 "예시 데이터" 배지가 붙는다.
import type {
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
  return { candles, judgments, name: null, nextBefore };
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
