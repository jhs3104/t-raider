import type { RollingRun, SignalKindScore } from "../api/types";
import { roundTo, type Tone } from "./format";
import { formatKrw, rejectionLabel } from "./trading";

const DASH = "—";

/** 퍼센트 단위 값(-0.61)을 "-0.61%"로. 반올림해서 0이면 부호를 떼고, 없으면 대시. */
export function formatPct(value: number | null | undefined, digits = 2): string {
  if (value == null || Number.isNaN(value)) return DASH;
  const r = roundTo(value, digits);
  const body = Math.abs(r).toFixed(digits);
  return `${r > 0 ? "+" : r < 0 ? "-" : ""}${body}%`;
}

const KIND_ORDER = ["BREAKOUT", "PULLBACK", "REBOUND"];
const KIND_LABEL: Record<string, string> = { BREAKOUT: "돌파", PULLBACK: "눌림목", REBOUND: "반등" };
export const signalKindLabel = (kind: string): string => KIND_LABEL[kind] ?? kind;

const REASON_LABEL: Record<string, string> = {
  market_trend_down: "지수가 60일 이동평균 위가 아님",
  market_trend_unknown: "그날 지수 일봉이 없음",
  below_rebound_low: "다음 날 시가가 반등 저점 아래",
  below_pullback_low: "다음 날 시가가 눌림 저점 아래",
};
/** 측정에서만 나오는 사유를 먼저 보고, 나머지는 매매 화면의 사유 이름을 쓴다. */
export const measurementReasonLabel = (reason: string): string => REASON_LABEL[reason] ?? rejectionLabel(reason);

export interface CriterionCheck {
  id: string;
  label: string;
  met: boolean;
  value: string;
}

const positive = (v: number | null | undefined): boolean => v != null && !Number.isNaN(v) && v > 0;

/** ADR-0033 5.1의 기준 넷. 서버는 통과 여부만 주므로 어느 기준이 미달인지는 같은 규칙(SignalScoreSummary)으로 다시 낸다. */
export function signalCriteria(k: SignalKindScore): CriterionCheck[] {
  return [
    { id: "samples", label: `채점 ${k.minSignals}건 이상`, met: k.signals >= k.minSignals, value: `${k.signals.toLocaleString("en-US")}건` },
    { id: "mean", label: "평균 초과수익 > 0", met: positive(k.meanExcessOverMembersPct), value: formatPct(k.meanExcessOverMembersPct) },
    { id: "ciLower", label: "95% 신뢰구간 하한 > 0", met: positive(k.ci95LowerPct), value: formatPct(k.ci95LowerPct) },
    {
      id: "halves",
      label: "앞·뒤 절반 평균 모두 > 0",
      met: positive(k.firstHalfMeanPct) && positive(k.secondHalfMeanPct),
      value: `${formatPct(k.firstHalfMeanPct)} / ${formatPct(k.secondHalfMeanPct)}`,
    },
  ];
}

export interface SignalKindPair {
  kind: string;
  ruleId: string;
  off: SignalKindScore | null;
  on: SignalKindScore | null;
}

/** 종류마다 시장 추세 관문을 끈 것과 켠 것을 한 줄로 묶는다. 순서는 돌파, 눌림목, 반등, 그 밖. */
export function pairSignalKinds(kinds: SignalKindScore[]): SignalKindPair[] {
  const byKind = new Map<string, SignalKindPair>();
  for (const k of kinds) {
    const pair = byKind.get(k.kind) ?? { kind: k.kind, ruleId: k.ruleId, off: null, on: null };
    if (k.marketTrendGate) pair.on = k;
    else pair.off = k;
    byKind.set(k.kind, pair);
  }
  const rank = (kind: string) => {
    const i = KIND_ORDER.indexOf(kind);
    return i < 0 ? KIND_ORDER.length : i;
  };
  return [...byKind.values()].sort((a, b) => rank(a.kind) - rank(b.kind));
}

export interface IntervalDomain {
  min: number;
  max: number;
  step: number;
}

const STEPS = [0.25, 0.5, 1, 2, 2.5, 5, 10, 20, 25, 50];
const MAX_TICK_GAPS = 7;

/** 신뢰구간 그림의 가로 범위. 0을 늘 넣고, 눈금 단위로 바깥쪽에 맞춘다. 모든 줄이 같은 범위를 써야 0선이 한 줄로 이어진다. */
export function intervalDomain(values: (number | null | undefined)[]): IntervalDomain {
  const vs = values.filter((v): v is number => v != null && Number.isFinite(v));
  if (vs.length === 0) return { min: -1, max: 1, step: 0.5 };
  const lo = Math.min(0, ...vs);
  const hi = Math.max(0, ...vs);
  const span = hi - lo || 1;
  const step = STEPS.find((s) => span / s <= MAX_TICK_GAPS - 1) ?? STEPS[STEPS.length - 1]!;
  const min = Math.floor(lo / step) * step;
  const max = Math.ceil(hi / step) * step;
  return { min: min === 0 && lo < 0 ? -step : min, max: max === 0 && hi > 0 ? step : max, step };
}

/** 값의 가로 위치(0~100). 범위 밖은 끝에 붙인다. */
export function positionPct(value: number, d: IntervalDomain): number {
  const span = d.max - d.min || 1;
  return Math.min(100, Math.max(0, ((value - d.min) / span) * 100));
}

export function axisTicks(d: IntervalDomain): number[] {
  const ticks: number[] = [];
  for (let v = d.min; v <= d.max + d.step / 1000; v += d.step) ticks.push(Number(v.toFixed(4)) + 0);
  return ticks.map((t) => (Object.is(t, -0) ? 0 : t));
}

/** 신뢰구간 전체가 0 위면 up, 전체가 아래면 down, 0을 걸치면 neutral(우연과 구별되지 않음). */
export function intervalTone(lower: number | null | undefined, upper: number | null | undefined): Tone {
  if (lower == null || upper == null) return "neutral";
  if (lower > 0) return "up";
  if (upper < 0) return "down";
  return "neutral";
}

/** 창의 2/3 이상(RollingBacktestSummary: positive x 3 >= windows x 2)에 필요한 플러스 창 수. */
export const positiveWindowsNeeded = (windows: number): number => Math.ceil((windows * 2) / 3);

/** ADR-0033 5.2의 기준 셋. 통과 여부는 서버가 낸 값을 그대로 쓴다. */
export function rollingCriteria(r: RollingRun): CriterionCheck[] {
  return [
    {
      id: "mostlyPositive",
      label: "창의 2/3 이상 순손익 > 0",
      met: r.mostlyPositive,
      value: `${r.positiveWindows} / ${r.windowCount}창 (${positiveWindowsNeeded(r.windowCount)} 이상)`,
    },
    { id: "medianPositive", label: "순손익 중앙값 > 0", met: r.medianPositive, value: formatKrw(r.medianNetPnlKrw, true) },
    {
      id: "drawdownWithinLimit",
      label: "최대 낙폭 중앙값 ≤ 한도",
      met: r.drawdownWithinLimit,
      value: `${formatKrw(r.medianMaxDrawdownKrw)} / 한도 ${formatKrw(r.drawdownLimitKrw)}`,
    },
  ];
}

export interface WindowBar {
  x: number;
  width: number;
  y: number;
  height: number;
  tone: Tone;
}

/** 창별 순손익 막대. 0선은 가운데(h/2)이고, maxAbs가 반 높이다. 두 실행이 같은 maxAbs를 쓰면 높이를 견줄 수 있다. */
export function windowBars(values: number[], w: number, h: number, maxAbs: number): WindowBar[] {
  const n = values.length;
  if (n === 0) return [];
  const half = h / 2;
  const scale = maxAbs > 0 ? half / maxAbs : 0;
  const width = w / n;
  return values.map((v, i) => {
    const size = Math.min(half, Math.abs(v) * scale);
    return { x: i * width, width, y: v > 0 ? half - size : half, height: size, tone: v > 0 ? "up" : v < 0 ? "down" : "neutral" };
  });
}

/** 오래 도는 측정의 지난 시간: "45초", "3분 05초". */
export function formatElapsed(sec: number): string {
  const s = Math.max(0, Math.floor(sec));
  if (s < 60) return `${s}초`;
  return `${Math.floor(s / 60)}분 ${String(s % 60).padStart(2, "0")}초`;
}

/** 축 끝값: 값 이상의 가장 작은 {1, 1.5, 2, 2.5, 3, 4, 5, 7, 10} x 10^n. */
export function niceCeil(value: number): number {
  if (!(value > 0)) return 0;
  const p = 10 ** Math.floor(Math.log10(value));
  const m = [1, 1.5, 2, 2.5, 3, 4, 5, 7, 10].find((x) => x * p >= value - 1e-9) ?? 10;
  return Math.round(m * p);
}

/** 축 이름표용 짧은 금액: 1만 원 이상은 "70만원", 그 아래는 "5,000원". */
export function formatKrwShort(value: number, signed = false): string {
  const sign = value > 0 ? (signed ? "+" : "") : value < 0 ? "-" : "";
  const a = Math.abs(value);
  const body = a >= 10_000 ? `${Number((a / 10_000).toFixed(1))}만원` : `${a.toLocaleString("en-US")}원`;
  return `${sign}${body}`;
}
