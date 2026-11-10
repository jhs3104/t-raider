import { describe, expect, it } from "vitest";
import type { Candle, CandleJudgment } from "../api/types";
import { chartCaption, chartTime, chartTimeToMs, crosshairLabel, judgmentMarkers, mergeCandles, movingAverage, parseInstant, prependedCount } from "./chart";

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

describe("chartTime time zones", () => {
  const kst9am = Date.UTC(2026, 10, 6, 9, 0, 0) / 1000;

  it("reads offset-less ISO strings as UTC, not as the browser's local time", () => {
    expect(parseInstant("2026-11-06T00:00:00").toISOString()).toBe("2026-11-06T00:00:00.000Z");
    expect(chartTime("2026-11-06T00:00:00", "1m")).toBe(kst9am);
  });

  it("gives the same answer for Z, +00:00 and +09:00 spellings of one instant", () => {
    const a = chartTime("2026-11-06T00:00:00Z", "1m");
    expect(chartTime("2026-11-06T00:00:00+00:00", "1m")).toBe(a);
    expect(chartTime("2026-11-06T09:00:00+09:00", "1m")).toBe(a);
    expect(chartTime("2026-11-05T19:00:00-05:00", "1m")).toBe(a);
  });

  it("dates US daily candles by the New York trading date, not the Korean date", () => {
    // 2026-11-05 뉴욕 16:00(EST) = 2026-11-05T21:00Z = 한국 11월 6일 06:00. 한국 날짜로 찍으면 하루 밀린다.
    expect(chartTime("2026-11-05T21:00:00Z", "1d", "US")).toBe("2026-11-05");
    expect(chartTime("2026-11-05T21:00:00Z", "1d", "KR")).toBe("2026-11-06");
    // 정규장 시작(09:30 EST = 14:30Z)과 한국 자정 표기(15:00Z 전날 = 한국 00:00)도 같은 거래일이다.
    expect(chartTime("2026-11-05T14:30:00Z", "1d", "US")).toBe("2026-11-05");
    expect(chartTime("2026-11-05T15:00:00+00:00", "1d", "US")).toBe("2026-11-05");
  });

  it("shows US minute candles in Korean time and adds New York time to the crosshair label", () => {
    const t = chartTime("2026-11-05T14:30:00Z", "1m", "US"); // 한국 23:30, 뉴욕 09:30
    expect(crosshairLabel(t, "1m", "US")).toBe("11/05 23:30 한국 (뉴욕 09:30)");
    expect(crosshairLabel(t, "1m", "KR")).toBe("11/05 23:30");
    expect(crosshairLabel("2026-11-05", "1d", "US")).toBe("2026-11-05");
  });

  it("names the time zone and currency in the caption", () => {
    expect(chartCaption("KR", "1m")).toContain("한국 시간");
    expect(chartCaption("US", "1d")).toContain("뉴욕");
    expect(chartCaption("US", "1m")).toContain("USD");
  });
});

describe("mergeCandles / prependedCount", () => {
  it("merges pages oldest first and lets the later list win on the same time", () => {
    const older = [candle("2026-11-03T00:00:00Z", 1), candle("2026-11-04T00:00:00Z", 2)];
    const latest = [candle("2026-11-04T00:00:00Z", 22), candle("2026-11-05T00:00:00Z", 3)];
    const merged = mergeCandles(latest, older); // 순서와 상관없이 시간순
    expect(merged.map((c) => c.time)).toEqual(["2026-11-03T00:00:00Z", "2026-11-04T00:00:00Z", "2026-11-05T00:00:00Z"]);
    expect(mergeCandles(older, latest).find((c) => c.time === "2026-11-04T00:00:00Z")!.close).toBe(22);
  });

  it("treats the same instant in different spellings as one candle", () => {
    const merged = mergeCandles([candle("2026-11-04T00:00:00Z", 1)], [candle("2026-11-04T09:00:00+09:00", 2)]);
    expect(merged).toHaveLength(1);
  });

  it("counts how many candles were put in front of the previous first candle", () => {
    const before = [candle("2026-11-04T00:00:00Z", 1), candle("2026-11-05T00:00:00Z", 2)];
    const after = mergeCandles([candle("2026-11-02T00:00:00Z", 0), candle("2026-11-03T00:00:00Z", 0)], before);
    expect(prependedCount(before[0], after)).toBe(2);
    expect(prependedCount(before[0], before)).toBe(0);
    expect(prependedCount(undefined, after)).toBe(0);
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

describe("chartTimeToMs", () => {
  it("undoes the Korean shift of minute candles", () => {
    const iso = "2026-11-06T01:05:00Z";
    expect(chartTimeToMs(chartTime(iso, "1m") as number, [], "1m", "KR")).toBe(Date.parse(iso));
  });
  it("uses the matching daily bar time, else the date at UTC midnight", () => {
    const bars = [candle("2026-11-05T15:00:00Z", 1)];
    expect(chartTimeToMs("2026-11-06", bars, "1d", "KR")).toBe(Date.parse("2026-11-05T15:00:00Z"));
    expect(chartTimeToMs("2026-11-09", bars, "1d", "KR")).toBe(Date.parse("2026-11-09T00:00:00Z"));
  });
});
