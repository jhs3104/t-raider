// 서버가 꺼져 있을 때 화면을 채우는 예시 데이터. 숫자와 기사는 승인된 시안의 예시 값이다.
// 실제 데이터가 아니므로 이 데이터를 쓰는 화면에는 항상 "예시 데이터" 배지가 붙는다.
import type {
  Accuracy,
  AccuracyRow,
  Briefing,
  CandleInterval,
  Candles,
  Horizon,
  Judgment,
  NewsItem,
  NewsQuery,
  Overview,
  Status,
  ThemeCandidate,
  ThemeRow,
  WatchlistItem,
} from "./types";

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
      sourceType: "NAVER_NEWS",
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
      publisher: "네이버 뉴스",
      sourceType: "NAVER_NEWS",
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
      sourceType: "NAVER_NEWS",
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
      publisher: "네이버 뉴스",
      sourceType: "NAVER_NEWS",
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
    { themeId: "ai-semiconductor", name: "AI 반도체", articles7d: 42, growth: 0.35, positiveRatio: 0.64, symbols: ["000001", "000660", "NVDA"] },
    { themeId: "battery", name: "2차전지", articles7d: 18, growth: -0.12, positiveRatio: 0.41, symbols: ["000003"] },
    { themeId: "defense", name: "방산", articles7d: 11, growth: 0.1, positiveRatio: 0.73, symbols: [] },
    { themeId: "nuclear", name: "원전", articles7d: 7, growth: null, positiveRatio: 0.57, symbols: [] },
    { themeId: "bio", name: "바이오", articles7d: 3, growth: -0.4, positiveRatio: 0.33, symbols: ["000002"] },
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
export function sampleCandles(symbol: string, interval: CandleInterval, count: number, now = new Date()): Candles {
  const step = interval === "1d" ? 86_400 : 60;
  const end = Math.floor(now.getTime() / 1000 / step) * step;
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
  return { candles, judgments };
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
