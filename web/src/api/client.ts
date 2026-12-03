import type {
  Accuracy,
  AgentAccuracy,
  AgentFlow,
  AgentKind,
  AgentMessage,
  AgentSummary,
  ChartJudgmentCreated,
  ChartJudgments,
  ApiErrorBody,
  Briefing,
  CandleInterval,
  Candles,
  Drawing,
  DrawingInput,
  GlobalIndicators,
  MarketCode,
  Heatmap,
  HeatmapIndexId,
  Horizon,
  NewsItem,
  NewsQuery,
  Overview,
  Status,
  TossCredentialStatus,
  ThemeCandidate,
  ThemeCandidateApproval,
  ThemeRow,
  StockSearchItem,
  WatchlistItem,
  WatchlistRequest,
  BacktestSummary,
  RollingBacktestRequest,
  RollingBacktestRun,
  SignalScoreRun,
  ClosedTrade,
  GoLiveGate,
  KillAction,
  TradingLimits,
  TradingOrder,
  TradingPosition,
  TradingStatus,
} from "./types";
import type { LabelEntry, LabelQueueItem, LabelRequest, LabelValue, ModelCheckReport, ModelCheckStatus } from "./types.modelcheck";

/** 서버가 답한 오류(400, 404 등). 메시지는 서버가 보낸 한국어 그대로. */
export class ApiError extends Error {
  readonly status: number;
  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

/**
 * 서버에 닿지 못함(꺼져 있거나 개발 서버 프록시가 연결하지 못함).
 * 이 탭에서 서버가 한 번도 답하지 않았으면 화면은 예시 데이터를, 답한 적이 있으면 마지막 데이터와 연결 끊김 표시를 보인다.
 */
export class ApiUnreachable extends Error {
  constructor() {
    super("서버에 연결하지 못했습니다");
  }
}

// ---- 연결 상태: 메뉴 맨 아래 표시에 쓴다 ----

type Connection = "unknown" | "online" | "offline";
let connection: Connection = "unknown";
const listeners = new Set<() => void>();

function setConnection(next: Connection) {
  if (connection === next) return;
  connection = next;
  listeners.forEach((l) => l());
}

export const connectionStore = {
  get: (): Connection => connection,
  subscribe(listener: () => void): () => void {
    listeners.add(listener);
    return () => listeners.delete(listener);
  },
};

// ---- 이 탭(페이지 세션)에서 서버가 마지막으로 정상 응답한 시각. 새로 고치면 처음부터 ----

let lastServerAnswerAt: Date | null = null;

/** 한 번도 정상 응답을 받지 못했으면 null. 그때만 예시 데이터를 쓴다. */
export function lastServerDataAt(): Date | null {
  return lastServerAnswerAt;
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  let res: Response;
  try {
    res = await fetch(path, { headers: { Accept: "application/json", ...init?.headers }, ...init });
  } catch {
    setConnection("offline");
    throw new ApiUnreachable();
  }
  const isJson = res.headers.get("content-type")?.includes("json") ?? false;
  if (!res.ok) {
    if (isJson) {
      setConnection("online");
      const body = (await res.json().catch(() => null)) as ApiErrorBody | null;
      throw new ApiError(res.status, body?.error ?? `요청이 실패했습니다 (${res.status})`);
    }
    // JSON이 아닌 5xx는 개발 서버 프록시가 백엔드에 닿지 못한 경우다.
    if (res.status >= 500) {
      setConnection("offline");
      throw new ApiUnreachable();
    }
    throw new ApiError(res.status, `요청이 실패했습니다 (${res.status})`);
  }
  lastServerAnswerAt = new Date();
  setConnection("online");
  if (res.status === 204 || !isJson) return undefined as T;
  return (await res.json()) as T;
}

function query(params: Record<string, string | number | boolean | undefined>): string {
  const q = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) if (v !== undefined) q.set(k, String(v));
  const s = q.toString();
  return s ? `?${s}` : "";
}

export const api = {
  overview: () => request<Overview>("/api/overview"),
  globalIndicators: () => request<GlobalIndicators>("/api/global-indicators"),
  heatmap: (index: HeatmapIndexId) => request<Heatmap>(`/api/heatmaps/${index}`),
  news: (q: NewsQuery = {}) =>
    request<NewsItem[]>(`/api/news${query({ verdict: q.verdict, market: q.market, owned: q.owned || undefined, page: q.page, size: q.size })}`),
  candles: (symbol: string, interval: CandleInterval, count: number, before?: string) =>
    request<Candles>(`/api/instruments/${encodeURIComponent(symbol)}/candles${query({ interval, count, before })}`),
  drawings: (symbol: string, interval: CandleInterval) =>
    request<Drawing[]>(`/api/instruments/${encodeURIComponent(symbol)}/drawings${query({ interval })}`),
  addDrawing: (symbol: string, interval: CandleInterval, input: DrawingInput) =>
    request<Drawing[]>(`/api/instruments/${encodeURIComponent(symbol)}/drawings`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ interval, ...input }),
    }),
  removeDrawing: (symbol: string, id: string) =>
    request<void>(`/api/instruments/${encodeURIComponent(symbol)}/drawings/${encodeURIComponent(id)}`, { method: "DELETE" }),
  clearDrawings: (symbol: string, interval: CandleInterval) =>
    request<void>(`/api/instruments/${encodeURIComponent(symbol)}/drawings${query({ interval })}`, { method: "DELETE" }),
  chartJudgments: (symbol: string) => request<ChartJudgments>(`/api/instruments/${encodeURIComponent(symbol)}/chart-judgments`),
  judgeChart: (symbol: string) =>
    request<ChartJudgmentCreated>(`/api/instruments/${encodeURIComponent(symbol)}/chart-judgments`, { method: "POST" }),
  themes: () => request<ThemeRow[]>("/api/themes"),
  themeCandidates: () => request<ThemeCandidate[]>("/api/theme-candidates"),
  approveThemeCandidate: (name: string) =>
    request<ThemeCandidateApproval>(`/api/theme-candidates/${encodeURIComponent(name)}/approve`, { method: "POST" }),
  briefings: () => request<Briefing[]>("/api/briefings"),
  accuracy: (horizon: Horizon, includeLate: boolean) => request<Accuracy>(`/api/accuracy${query({ horizon, includeLate })}`),
  searchStocks: (q: string, limit = 8) => request<StockSearchItem[]>(`/api/stocks${query({ q, limit })}`),
  watchlist: () => request<WatchlistItem[]>("/api/watchlist"),
  addToWatchlist: (body: WatchlistRequest) =>
    request<WatchlistItem[]>("/api/watchlist", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(body),
    }),
  removeFromWatchlist: (symbol: string) => request<void>(`/api/watchlist/${encodeURIComponent(symbol)}`, { method: "DELETE" }),
  modelCheckQueue: (market: MarketCode | undefined, limit: number) => request<LabelQueueItem[]>(`/api/model-check/queue${query({ market, limit })}`),
  modelCheckLabels: (limit: number) => request<LabelEntry[]>(`/api/model-check/labels${query({ limit })}`),
  putLabel: (target: LabelRequest, label: LabelValue, note?: string) =>
    request<LabelEntry>("/api/model-check/labels", {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ ...target, label, note }),
    }),
  deleteLabel: (target: LabelRequest) =>
    request<void>("/api/model-check/labels", {
      method: "DELETE",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(target),
    }),
  modelCheckReport: () => request<ModelCheckReport>("/api/model-check/report"),
  modelCheckStatus: () => request<ModelCheckStatus>("/api/model-check/status"),
  status: () => request<Status>("/api/status"),
  tossCredential: () => request<TossCredentialStatus>("/api/settings/toss-credential"),
  saveTossCredential: (clientId: string, clientSecret: string, replaceUnreadable = false) =>
    request<TossCredentialStatus>("/api/settings/toss-credential", {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ clientId, clientSecret, replaceUnreadable }),
    }),
  deleteTossCredential: () => request<TossCredentialStatus>("/api/settings/toss-credential", { method: "DELETE" }),
  tradingStatus: () => request<TradingStatus>("/api/trading/status"),
  tradingPositions: () => request<TradingPosition[]>("/api/trading/positions"),
  tradingOrders: (limit = 50) => request<TradingOrder[]>(`/api/trading/orders${query({ limit })}`),
  tradingLimits: () => request<TradingLimits>("/api/trading/limits"),
  tradingClosedTrades: () => request<ClosedTrade[]>("/api/trading/closed-trades"),
  /** 돌린 백테스트가 없으면 서버가 200과 JSON null을 준다. */
  latestBacktest: () => request<BacktestSummary | null | undefined>("/api/trading/backtests/latest"),
  /** 신호 채점·시작일을 옮기는 백테스트(ADR-0033)의 마지막 결과. 없으면 JSON null. */
  latestSignalScores: () => request<SignalScoreRun | null | undefined>("/api/trading/backtests/signal-scores/latest"),
  latestRollingBacktest: () => request<RollingBacktestRun | null | undefined>("/api/trading/backtests/rolling/latest"),
  /** 끝날 때까지 답하지 않는다(몇 분). 측정과 백테스트는 한 번에 하나만 돈다(409). */
  runSignalScores: (from?: string, to?: string) =>
    request<SignalScoreRun>("/api/trading/backtests/signal-scores", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ from, to }),
    }),
  runRollingBacktest: (body: RollingBacktestRequest) =>
    request<RollingBacktestRun>("/api/trading/backtests/rolling", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(body),
    }),
  goLiveGate: () => request<GoLiveGate>("/api/trading/go-live-gate"),
  agentSummary: (sinceHours = 24) => request<AgentSummary>(`/api/agents/summary${query({ sinceHours })}`),
  agentMessages: (agent?: AgentKind, limit = 50) => request<AgentMessage[]>(`/api/agents/messages${query({ agent, limit })}`),
  agentFlow: (id: string) => request<AgentFlow>(`/api/agents/messages/${encodeURIComponent(id)}/flow`),
  agentAccuracy: () => request<AgentAccuracy>("/api/agents/accuracy"),
  setKillSwitch: (action: KillAction, confirm = false) =>
    request<TradingStatus>("/api/trading/kill-switch", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ action, confirm }),
    }),
  runBacktest: (from: string, to: string, priceOnly: boolean, entryPaths?: string[], exitPolicy?: "FIXED" | "LEVEL") =>
    request<BacktestSummary>("/api/trading/backtests", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ from, to, priceOnly, entryPaths, exitPolicy }),
    }),
};
