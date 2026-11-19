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
