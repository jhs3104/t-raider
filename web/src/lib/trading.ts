import type { KillLevel, TradingLimits } from "../api/types";

/** 값/한도를 0~1로. 한도가 0 이하면 0. */
export function usageRatio(used: number, limit: number): number {
  if (!(limit > 0) || !Number.isFinite(used)) return 0;
  return Math.min(1, Math.max(0, used / limit));
}

/** 오늘 손실이 일일 손실 한도를 얼마나 썼는가. 이익이면 0. */
export function lossUsage(limits: Pick<TradingLimits, "realizedPnlKrw" | "dailyLossKrw">): number {
  return usageRatio(Math.max(0, -limits.realizedPnlKrw), Math.abs(limits.dailyLossKrw));
}

export const KILL_LEVEL_LABEL: Record<KillLevel, string> = {
  NONE: "정상",
  PAUSE_ENTRIES: "신규 매수 중지",
  HALT: "전체 정지",
};

const SOURCE_LABEL: Record<string, string> = {
  db: "화면 또는 API에서 건 정지",
  file: "정지 파일",
  unreadable: "정지 상태를 읽지 못함(안전을 위해 정지로 취급)",
};

export function killSourceLabel(source: string | null): string | null {
  if (!source) return null;
  return SOURCE_LABEL[source] ?? source;
}

const STATUS_LABEL: Record<string, string> = {
  FILLED: "체결",
  PENDING: "대기",
  SUBMITTED: "접수",
  REJECTED: "거절",
  CANCELLED: "취소",
  UNKNOWN: "확인 필요",
};
export const orderStatusLabel = (s: string): string => STATUS_LABEL[s] ?? s;

const KIND_LABEL: Record<string, string> = { ENTRY: "진입", EXIT: "청산", PROTECTIVE: "보호" };
export const orderKindLabel = (k: string): string => KIND_LABEL[k] ?? k;

export const sideLabel = (s: string): string => (s === "BUY" ? "매수" : s === "SELL" ? "매도" : s);

const REJECTION_LABEL: Record<string, string> = {
  not_index_member: "지수 구성 종목이 아님",
  membership_missing_or_stale: "구성 종목이 없거나 오래됨",
  over_candidate_cap: "후보 상한 초과",
  market_closed: "장이 닫힘",
  no_quote: "시세 없음",
  stale_quote: "시세가 오래됨",
  not_above_sma: "20일 이동평균 아래",
  short_price_history: "일봉이 모자람",
  held_or_order_open: "이미 보유·주문 중",
  judgment_already_used: "이미 쓴 판정",
  breakout_already_used: "이미 쓴 돌파 신호",
  no_exchange_rate: "환율을 모름",
  quantity_below_one: "수량 1주 미만",
  market_mismatch: "시장이 맞지 않음",
  broker_rejected: "증권사(모의) 거절",
  entries_blocked: "신규 매수 중지·꺼짐",
  no_breakout: "돌파 신호 없음",
  volume_too_low: "거래량이 모자람",
  not_enough_room: "위로 남은 자리가 모자람(손익비)",
  no_level_data: "지지·저항선을 계산할 일봉이 모자람",
  no_completed_bar: "완결된 일봉이 없음",
  scan_error: "일봉을 받지 못함",
  taken_by_judgment_path: "판정 경로가 이미 고른 종목",
};

const PATH_LABEL: Record<string, string> = { "entry.judgment_sma": "판정 경로 (뉴스 + 이동평균)", "entry.breakout": "돌파 경로 (가격만)" };
/** 진입 경로의 규칙 ID를 화면 이름으로. 모르는 ID는 그대로 둔다. */
export const pathLabel = (id: string): string => PATH_LABEL[id] ?? id;

/** 훑기 진행을 한 줄로: "30/30종목 훑음 · 신호 3". 끝나지 않았으면 그렇게 말한다. */
export function scanProgressText(scan: { finished: boolean; scanned: number; total: number; hits: number }): string {
  const done = scan.finished ? "훑기 끝" : "훑는 중";
  return `${done} · ${scan.scanned}/${scan.total}종목 · 신호 ${scan.hits}`;
}

/** 보유 종목의 청산 정책을 한 줄로. 옛 종목은 고정 손절·익절이다. */
export function exitPolicyLabel(p: { exitPolicy: string; trailing: boolean }): string {
  if (p.exitPolicy !== "LEVEL") return "고정 손절·익절";
  return p.trailing ? "추적 손절 중" : "지지선 손절";
}

/** 현재가에서 가격 수준까지의 거리(%). 위면 +, 아래면 -. 현재가나 수준을 모르면 null. 사실 계산이고 판단이 아니다. */
export function levelGapPct(level: number | null | undefined, last: number | null | undefined): number | null {
  if (level == null || last == null || !(last > 0)) return null;
  return ((level - last) / last) * 100;
}

/** 거리 표기: "+12.0%", "-4.8%". */
export function formatGapPct(gap: number): string {
  return `${gap > 0 ? "+" : ""}${gap.toFixed(1)}%`;
}

/** 탈락 사유 이름을 화면 문구로. 한도에 막힌 건 "한도: 이름"이다. 모르는 이름은 그대로 둔다. */
export function rejectionLabel(reason: string): string {
  if (reason.startsWith("limit:")) return `한도에 막힘 (${reason.slice("limit:".length)})`;
  return REJECTION_LABEL[reason] ?? reason;
}

/** 탈락 사유를 건수가 많은 순으로 위에서 n개만. 나머지는 합쳐서 돌려준다. */
export function topRejections(rejections: Record<string, number>, n = 3): { top: [string, number][]; restCount: number } {
  const all = Object.entries(rejections)
    .filter(([, c]) => c > 0)
    .sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]));
  return { top: all.slice(0, n), restCount: all.slice(n).reduce((s, [, c]) => s + c, 0) };
}

/** 선정 규칙 한 줄. 범위에 따라 다르다. */
export function selectionRuleText(scope: string, maxCandidates: number): string {
  if (scope === "WATCHLIST") return "관심 종목 중에서 진입 판정이 있는 종목을 후보로 삼습니다.";
  return `지수 구성 종목(코스피200·S&P500·나스닥100) 가운데 진입 조건을 채운 호재 판정이 있는 종목을 확률이 높은 순으로 최대 ${maxCandidates}개 후보로 삼습니다. 마지막 종가가 20일 이동평균 위일 때만 사고, 보유 종목은 구성 종목에서 빠져도 끝까지 관리합니다. 돌파 경로가 켜져 있으면 가격만 보고, 장이 끝난 뒤 하루 한 번 구성 종목의 일봉을 훑어 저항선·추세선 돌파 후보를 같은 상한 안에서 더합니다.`;
}

const STALE_LABEL: Record<string, string> = { quotes: "시세", judgments: "판정", indicators: "지표" };
export const staleLabel = (k: string): string => STALE_LABEL[k] ?? k;

/** 하트비트 경과 초를 "12초 전", "3분 전"으로. */
export function formatAgeSeconds(sec: number | null): string {
  if (sec == null) return "기록 없음";
  if (sec < 60) return `${sec}초 전`;
  if (sec < 3600) return `${Math.floor(sec / 60)}분 전`;
  return `${Math.floor(sec / 3600)}시간 전`;
}

/** 원 단위 금액. signed면 부호를 붙인다("+12,000원"). */
export function formatKrw(value: number | null | undefined, signed = false): string {
  if (value == null || Number.isNaN(value)) return "—";
  const r = Math.round(value);
  const body = Math.abs(r).toLocaleString("en-US");
  if (!signed) return `${r < 0 ? "-" : ""}${body}원`;
  return `${r > 0 ? "+" : r < 0 ? "-" : ""}${body}원`;
}

/** 기본 백테스트 기간(오늘 포함 days일 전부터 오늘까지). 한국 날짜. */
export function defaultBacktestRange(now: Date, days = 120): { from: string; to: string } {
  const day = (d: Date) => new Date(d.getTime() + 9 * 3600_000).toISOString().slice(0, 10);
  return { from: day(new Date(now.getTime() - days * 86_400_000)), to: day(now) };
}

/** 누적 손익 곡선을 SVG 좌표로. 0원 기준선의 y도 같이 돌려준다. */
export function equityPath(values: number[], w: number, h: number, pad = 4): { d: string; zeroY: number } | null {
  if (values.length < 2) return null;
  const lo = Math.min(0, ...values);
  const hi = Math.max(0, ...values);
  const span = hi - lo || 1;
  const x = (i: number) => (i / (values.length - 1)) * w;
  const y = (v: number) => pad + (1 - (v - lo) / span) * (h - pad * 2);
  const d = values.map((v, i) => `${i === 0 ? "M" : "L"}${x(i).toFixed(1)} ${y(v).toFixed(1)}`).join(" ");
  return { d, zeroY: y(0) };
}

const GATE_TITLE: Record<string, string> = {
  model_check_gate: "모델 확인: 정답 표시 수",
  judgment_sample_size: "판정 표본 수",
  judgment_net_excess_mean: "판정 순초과수익 평균",
  judgment_net_excess_ci_lower: "판정 순초과수익 신뢰구간 하한",
  paper_days: "모의 운용 기간",
  paper_closed_trades: "모의로 청산한 거래 수",
  paper_net_pnl: "모의 순손익(비용 뺀 값)",
  orders_without_record: "규칙·입력 기록이 빈 주문",
  kill_switch_drill: "비상 정지 훈련",
  broker_protective_orders: "증권사 보호 주문 확인",
  user_switch: "실거래 스위치(사용자가 직접 켬)",
};

const GATE_UNIT: Record<string, string> = {
  labels: "건",
  label: "건",
  count: "건",
  trades: "건",
  orders: "건",
  samples: "건",
  건: "건",
  days: "일",
  day: "일",
  일: "일",
  krw: "원",
  원: "원",
  "%": "%",
  pct: "%",
  percent: "%",
};

/** 0을 넘어야 하는 기준. 목표가 0이라 진행 막대가 뜻이 없다. */
const ABOVE_ZERO = new Set(["paper_net_pnl", "judgment_net_excess_mean", "judgment_net_excess_ci_lower"]);

export interface GateRow {
  title: string;
  /** manual은 "직접 확인" 배지, insufficient는 "데이터 부족". */
  kind: "manual" | "insufficient" | "above-zero" | "exact-zero" | "ratio";
  valueText: string | null;
  ratio: number | null;
}

export function gateUnitLabel(unit: string): string {
  return GATE_UNIT[unit.toLowerCase()] ?? unit;
}

export function describeCriterion(c: { id: string; title: string; current: number | null; target: number | null; unit: string }): GateRow {
  const title = GATE_TITLE[c.id] ?? c.title;
  if (c.unit.toLowerCase() === "manual") return { title, kind: "manual", valueText: null, ratio: null };
  if (c.current == null) return { title, kind: "insufficient", valueText: null, ratio: null };
  const u = gateUnitLabel(c.unit);
  const fmt = (v: number) => `${Number.isInteger(v) ? v.toLocaleString("en-US") : v.toFixed(2)} ${u}`;
  if (ABOVE_ZERO.has(c.id)) return { title, kind: "above-zero", valueText: `현재 ${fmt(c.current)} (기준: 0 초과)`, ratio: null };
  if (c.target == null || c.target === 0) return { title, kind: "exact-zero", valueText: `${fmt(c.current)} (기준: ${fmt(c.target ?? 0)})`, ratio: null };
  return { title, kind: "ratio", valueText: `${fmt(c.current)} / ${fmt(c.target)}`, ratio: usageRatio(Math.max(0, c.current), c.target) };
}
