import { describe, expect, it } from "vitest";
import type { Candle, CandleJudgment } from "../api/types";
import { chartTime, judgmentMarkers, movingAverage } from "./chart";

const candle = (time: string, close: number): Candle => ({ time, open: close, high: close, low: close, close, volume: 1 });

describe("chartTime", () => {
  it("uses the Korean calendar date for daily candles", () => {
    // 한국 자정(15:00Z 전날)과 UTC 자정 모두 같은 한국 날짜가 된다.
    expect(chartTime("2026-11-05T15:00:00Z", "1d")).toBe("2026-11-06");
    expect(chartTime("2026-11-06T00:00:00Z", "1d")).toBe("2026-11-06");
  });

  it("shifts minute candles to Korean wall-clock seconds", () => {
    expect(chartTime("2026-11-06T00:00:00Z", "1m")).toBe(Date.UTC(2026, 10, 6, 9, 0, 0) / 1000);
  });
});

describe("movingAverage", () => {
  it("starts once enough candles exist", () => {
    const cs = [1, 2, 3, 4].map((c, i) => candle(`2026-11-0${i + 1}T00:00:00Z`, c));
    expect(movingAverage(cs, 3, "1d")).toEqual([
      { time: "2026-11-03", value: 2 },
      { time: "2026-11-04", value: 3 },
    ]);
  });
});

describe("judgmentMarkers", () => {
  const candles = [candle("2026-11-04T00:00:00Z", 1), candle("2026-11-05T00:00:00Z", 1), candle("2026-11-06T00:00:00Z", 1)];
  const j = (verdict: CandleJudgment["verdict"], publishedAt: string, withheld = false): CandleJudgment => ({
    articleId: publishedAt,
    title: "t",
    modelId: "jev",
    verdict,
    label: withheld ? "판단 보류" : verdict === "POSITIVE" ? "호재" : "악재",
    probability: 0.8,
    withheld,
    late: false,
    publishedAt,
    judgedAt: publishedAt,
  });

  it("puts 호재 below the bar and 악재 above it, on the candle the article falls in", () => {
    const markers = judgmentMarkers(candles, [j("POSITIVE", "2026-11-05T03:00:00Z"), j("NEGATIVE", "2026-11-06T01:00:00Z")], "1d", { up: "R", down: "B", neutral: "G" });
    expect(markers).toEqual([
      { time: "2026-11-05", position: "belowBar", shape: "arrowUp", color: "R", text: "호재" },
      { time: "2026-11-06", position: "aboveBar", shape: "arrowDown", color: "B", text: "악재" },
    ]);
  });

  it("drops articles published before the first candle and marks withheld ones as circles", () => {
    const markers = judgmentMarkers(candles, [j("POSITIVE", "2026-10-01T00:00:00Z"), j("POSITIVE", "2026-11-06T02:00:00Z", true)], "1d", { up: "R", down: "B", neutral: "G" });
    expect(markers).toEqual([{ time: "2026-11-06", position: "inBar", shape: "circle", color: "G", text: "보류" }]);
  });
});
