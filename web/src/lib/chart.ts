import type { Candle, CandleInterval, CandleJudgment, MarketCode } from "../api/types";
import { KST_OFFSET_MS, round2 } from "./format";
import { IMPACT_LABEL, WITHHELD_SHORT } from "./labels";

/** Lightweight Charts에 넘기는 시각: 일봉은 "YYYY-MM-DD", 분봉은 한국 시간으로 옮긴 초. */
type ChartTime = string | number;

const KST_OFFSET_S = KST_OFFSET_MS / 1000;

const HAS_ZONE = /(Z|[+-]\d{2}:?\d{2})$/i;

/**
 * 서버는 봉 시각을 항상 UTC("...Z") 문자열로 준다. 오프셋이 없는 문자열이 오면 브라우저는 그것을 그 컴퓨터의 현지 시각으로
 * 읽어 시각이 어긋나므로, 서버 약속대로 UTC로 읽는다.
 */
export function parseInstant(iso: string): Date {
  return new Date(HAS_ZONE.test(iso) ? iso : `${iso}Z`);
}

const NY_DAY = new Intl.DateTimeFormat("en-CA", { timeZone: "America/New_York", year: "numeric", month: "2-digit", day: "2-digit" });
const NY_CLOCK = new Intl.DateTimeFormat("en-GB", { timeZone: "America/New_York", hour: "2-digit", minute: "2-digit", hourCycle: "h23" });

/**
 * 차트에 넘기는 시각.
 * - 분봉: 차트가 시각을 UTC로 그리므로 9시간을 더해 한국 시계 그대로 보이게 한다(국내·미국 모두 한국 시간).
 * - 국내 일봉: 한국 날짜.
 * - 미국 일봉: 미국 동부(뉴욕) 거래일 날짜. 한국 날짜로 찍으면 밤 거래 시간대 봉이 다음 날짜로 밀릴 수 있다.
 */
export function chartTime(iso: string, interval: CandleInterval, market: MarketCode = "KR"): ChartTime {
  const date = parseInstant(iso);
  if (interval === "1m") return Math.floor(date.getTime() / 1000) + KST_OFFSET_S;
  if (market === "US") return NY_DAY.format(date);
  return new Date(date.getTime() + KST_OFFSET_MS).toISOString().slice(0, 10);
}

/** 십자선 시간 표시. 분봉은 한국 시간, 미국 종목이면 뉴욕 시각을 괄호로 덧붙인다. 일봉(문자열)은 날짜 그대로. */
export function crosshairLabel(time: ChartTime, interval: CandleInterval, market: MarketCode): string {
  if (typeof time === "string") return time;
  const real = new Date((time - KST_OFFSET_S) * 1000); // chartTime이 더한 9시간을 되돌린 실제 시각
  const kst = new Date(time * 1000).toISOString();
  const base = `${kst.slice(5, 10).replace("-", "/")} ${kst.slice(11, 16)}`;
  return market === "US" && interval === "1m" ? `${base} 한국 (뉴욕 ${NY_CLOCK.format(real)})` : base;
}

/** 차트 아래에 적는 시간대·통화 안내. */
export function chartCaption(market: MarketCode, interval: CandleInterval): string {
  if (market === "KR") return interval === "1d" ? "시간: 한국 시간 날짜 · 가격: 원(KRW)" : "시간: 한국 시간(KST) · 가격: 원(KRW)";
  return interval === "1d" ? "시간: 미국 거래일 날짜(뉴욕 기준) · 가격: 달러(USD)" : "시간: 한국 시간(KST), 십자선에 뉴욕 시각 병기 · 가격: 달러(USD)";
}

/** 봉 합치기: 같은 시각은 뒤쪽 값으로 덮고, 오래된 봉부터 정렬한다. 더 이전 봉을 이어 붙이거나 최신 봉을 다시 읽을 때 쓴다. */
export function mergeCandles(...lists: Candle[][]): Candle[] {
  const byTime = new Map<number, Candle>();
  for (const list of lists) for (const c of list) byTime.set(parseInstant(c.time).getTime(), c);
  return [...byTime.entries()].sort((a, b) => a[0] - b[0]).map(([, c]) => c);
}

/** 합친 뒤 이전 첫 봉이 몇 번째로 밀렸는지(앞에 붙은 봉 개수). 못 찾으면 0. */
export function prependedCount(previousFirst: Candle | undefined, merged: Candle[]): number {
  if (!previousFirst) return 0;
  const t = parseInstant(previousFirst.time).getTime();
  return Math.max(0, merged.findIndex((c) => parseInstant(c.time).getTime() === t));
}

interface LinePoint {
  time: ChartTime;
  value: number;
}

/** 종가 단순 이동평균. 봉이 `period`개 모이기 전에는 점을 찍지 않는다. */
export function movingAverage(candles: Candle[], period: number, interval: CandleInterval, market: MarketCode = "KR"): LinePoint[] {
  const out: LinePoint[] = [];
  let sum = 0;
  candles.forEach((c, i) => {
    sum += c.close;
    if (i >= period) sum -= candles[i - period]!.close;
    if (i >= period - 1) out.push({ time: chartTime(c.time, interval, market), value: round2(sum / period) });
  });
  return out;
}

interface Palette {
  up: string;
  down: string;
  neutral: string;
}

interface Marker {
  time: ChartTime;
  position: "aboveBar" | "belowBar" | "inBar";
  shape: "arrowUp" | "arrowDown" | "circle";
  color: string;
  text: string;
}

/**
 * 판정을 차트 표시로 바꾼다. 기사가 발행된 시각이 속한 봉(발행 시각 이전에 시작한 마지막 봉)에 찍는다.
 * 첫 봉보다 먼저 나온 기사는 차트 범위 밖이라 뺀다.
 */
export function judgmentMarkers(
  candles: Candle[],
  judgments: CandleJudgment[],
  interval: CandleInterval,
  palette: Palette,
  market: MarketCode = "KR",
): Marker[] {
  const starts = candles.map((c) => parseInstant(c.time).getTime());
  const markers: { at: number; marker: Marker }[] = [];
  for (const j of judgments) {
    const published = new Date(j.publishedAt).getTime();
    let idx = -1;
    for (let i = 0; i < starts.length && starts[i]! <= published; i++) idx = i;
    if (idx < 0) continue;
    const time = chartTime(candles[idx]!.time, interval, market);
    let marker: Marker;
    if (j.withheld) marker = { time, position: "inBar", shape: "circle", color: palette.neutral, text: WITHHELD_SHORT };
    else if (j.verdict === "POSITIVE") marker = { time, position: "belowBar", shape: "arrowUp", color: palette.up, text: IMPACT_LABEL.POSITIVE };
    else if (j.verdict === "NEGATIVE") marker = { time, position: "aboveBar", shape: "arrowDown", color: palette.down, text: IMPACT_LABEL.NEGATIVE };
    else marker = { time, position: "inBar", shape: "circle", color: palette.neutral, text: IMPACT_LABEL.NEUTRAL };
    markers.push({ at: starts[idx]!, marker });
  }
  return markers.sort((a, b) => a.at - b.at).map((m) => m.marker);
}

/**
 * 차트가 알려 준 시각을 실제 시각(ms)으로 되돌린다. 분봉은 chartTime이 더한 9시간을 빼고,
 * 일봉(날짜)은 같은 날짜의 봉이 있으면 그 봉의 시각을, 없으면 그 날짜 UTC 자정을 쓴다.
 */
export function chartTimeToMs(time: string | number, candles: Candle[], interval: CandleInterval, market: MarketCode): number {
  if (typeof time === "number") return (time - KST_OFFSET_S) * 1000;
  const bar = candles.find((c) => chartTime(c.time, interval, market) === time);
  return bar ? parseInstant(bar.time).getTime() : Date.parse(`${time}T00:00:00Z`);
}
