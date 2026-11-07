import type { Candle, CandleInterval, CandleJudgment } from "../api/types";
import { KST_OFFSET_MS, round2 } from "./format";
import { IMPACT_LABEL, WITHHELD_SHORT } from "./labels";

/** Lightweight Charts에 넘기는 시각: 일봉은 "YYYY-MM-DD", 분봉은 한국 시간으로 옮긴 초. */
type ChartTime = string | number;

const KST_OFFSET_S = KST_OFFSET_MS / 1000;

/**
 * 일봉은 한국 날짜로 찍는다(토스 일봉이 한국 자정이든 UTC 자정이든 같은 날짜가 된다).
 * 분봉은 차트가 시각을 UTC로 그리므로 9시간을 더해 한국 시계 그대로 보이게 한다.
 */
export function chartTime(iso: string, interval: CandleInterval): ChartTime {
  const seconds = Math.floor(new Date(iso).getTime() / 1000) + KST_OFFSET_S;
  if (interval === "1m") return seconds;
  return new Date(seconds * 1000).toISOString().slice(0, 10);
}

interface LinePoint {
  time: ChartTime;
  value: number;
}

/** 종가 단순 이동평균. 봉이 `period`개 모이기 전에는 점을 찍지 않는다. */
export function movingAverage(candles: Candle[], period: number, interval: CandleInterval): LinePoint[] {
  const out: LinePoint[] = [];
  let sum = 0;
  candles.forEach((c, i) => {
    sum += c.close;
    if (i >= period) sum -= candles[i - period]!.close;
    if (i >= period - 1) out.push({ time: chartTime(c.time, interval), value: round2(sum / period) });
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
export function judgmentMarkers(candles: Candle[], judgments: CandleJudgment[], interval: CandleInterval, palette: Palette): Marker[] {
  const starts = candles.map((c) => new Date(c.time).getTime());
  const markers: { at: number; marker: Marker }[] = [];
  for (const j of judgments) {
    const published = new Date(j.publishedAt).getTime();
    let idx = -1;
    for (let i = 0; i < starts.length && starts[i]! <= published; i++) idx = i;
    if (idx < 0) continue;
    const time = chartTime(candles[idx]!.time, interval);
    let marker: Marker;
    if (j.withheld) marker = { time, position: "inBar", shape: "circle", color: palette.neutral, text: WITHHELD_SHORT };
    else if (j.verdict === "POSITIVE") marker = { time, position: "belowBar", shape: "arrowUp", color: palette.up, text: IMPACT_LABEL.POSITIVE };
    else if (j.verdict === "NEGATIVE") marker = { time, position: "aboveBar", shape: "arrowDown", color: palette.down, text: IMPACT_LABEL.NEGATIVE };
    else marker = { time, position: "inBar", shape: "circle", color: palette.neutral, text: IMPACT_LABEL.NEUTRAL };
    markers.push({ at: starts[idx]!, marker });
  }
  return markers.sort((a, b) => a.at - b.at).map((m) => m.marker);
}
