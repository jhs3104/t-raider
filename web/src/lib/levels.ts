import type { ChartLevels, DrawingInput, DrawingKind, DrawingPoint, PriceLevel } from "../api/types";
import { formatNumber } from "./format";

/** 시각(ms)과 가격. 선 계산용. */
export interface Pt {
  t: number;
  p: number;
}

export type DrawingTool = "horizontal" | "trend";

/** 두 점을 지나는 직선의 t 시각 가격. 시각이 같으면 null. */
export function projectPrice(a: Pt, b: Pt, t: number): number | null {
  if (a.t === b.t) return null;
  return a.p + ((b.p - a.p) * (t - a.t)) / (b.t - a.t);
}

/**
 * 추세선을 그릴 점들. 오래된 점부터 정렬하고, 마지막 봉 시각이 두 점보다 뒤면 그 자리까지 직선을 늘린다.
 * 두 점의 시각이 같으면 빈 목록(그릴 수 없다).
 */
export function trendSegment(a: Pt, b: Pt, lastT: number): Pt[] {
  if (a.t === b.t) return [];
  const [from, to] = a.t < b.t ? [a, b] : [b, a];
  if (lastT <= to.t) return [from, to];
  const p = projectPrice(from, to, lastT);
  return p == null ? [from, to] : [from, to, { t: lastT, p }];
}

const KIND_LABEL = { SUPPORT: "지지", RESISTANCE: "저항" } as const;

/** "저항 71,200 · 3회". 미국 종목은 소수 둘째 자리까지. */
export function levelTitle(level: PriceLevel, market: "KR" | "US"): string {
  return `${KIND_LABEL[level.kind]} ${formatNumber(level.price, market === "KR" ? 0 : 2)} · ${level.touches}회`;
}

/** 요약 한 줄에 쓸 항목들. 값이 없는 항목은 뺀다. */
export function summaryParts(summary: ChartLevels["summary"], market: "KR" | "US"): string[] {
  if (!summary) return [];
  const parts: string[] = [];
  if (summary.supportDistancePct != null) parts.push(`가까운 지지까지 −${formatNumber(summary.supportDistancePct, 1)}%`);
  if (summary.resistanceDistancePct != null) parts.push(`가까운 저항까지 +${formatNumber(summary.resistanceDistancePct, 1)}%`);
  if (summary.atr != null) parts.push(`ATR(14) ${formatNumber(summary.atr, market === "KR" ? 0 : 2)}`);
  if (summary.volumeRatio != null) parts.push(`거래량 20봉 평균의 ${formatNumber(summary.volumeRatio, 1)}배`);
  return parts;
}

/** 직접 그리기 상태: 도구가 추세선이면 첫 점을 들고 있다가 두 번째 점에서 완성한다. */
export interface DrawStep {
  pending: Pt | null;
  created: DrawingInput | null;
}

const point = (p: Pt): DrawingPoint => ({ time: new Date(p.t).toISOString(), price: p.p });

/** 차트를 한 번 눌렀을 때의 결과. 같은 시각을 두 번 누르면 두 번째는 무시한다. */
export function applyClick(tool: DrawingTool | null, pending: Pt | null, click: Pt): DrawStep {
  if (!tool || !(click.p > 0)) return { pending, created: null };
  if (tool === "horizontal") return { pending: null, created: { kind: "HORIZONTAL", price: click.p } };
  if (!pending) return { pending: click, created: null };
  if (pending.t === click.t) return { pending, created: null };
  return { pending: null, created: { kind: "TREND", from: point(pending), to: point(click) } };
}

export const DRAWING_KIND_LABEL: Record<DrawingKind, string> = { HORIZONTAL: "수평선", TREND: "추세선" };
