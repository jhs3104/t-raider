import { describe, expect, it } from "vitest";
import type { Candle, CandleJudgment } from "../api/types";
import {
  barJudgmentSummaries,
  chartCaption,
  chartJudgmentModel,
  chartTime,
  chartTimeToMs,
  crosshairLabel,
  judgmentCountsText,
  judgmentMarkers,
  judgmentRows,
  judgmentsFromLabel,
  mergeCandles,
  movingAverage,
  parseInstant,
  prependedCount,
} from "./chart";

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
  let seq = 0;
  const j = (verdict: CandleJudgment["verdict"], publishedAt: string, over: Partial<CandleJudgment> = {}): CandleJudgment => ({
    articleId: `a${++seq}`,
    title: "t",
    modelId: "jev",
    verdict,
    label: verdict === "POSITIVE" ? "호재" : verdict === "NEGATIVE" ? "악재" : "중립",
    probability: 0.8,
    withheld: false,
    late: false,
    publishedAt,
    judgedAt: publishedAt,
    ...over,
  });
  const palette = { up: "R", down: "B" };

  it("puts 호재 below the bar and 악재 above it, on the candle the article falls in", () => {
    const markers = judgmentMarkers(candles, [j("POSITIVE", "2026-11-05T03:00:00Z"), j("NEGATIVE", "2026-11-06T01:00:00Z")], "1d", palette);
    expect(markers).toEqual([
      { time: "2026-11-05", position: "belowBar", shape: "arrowUp", color: "R", text: "", size: 1 },
      { time: "2026-11-06", position: "aboveBar", shape: "arrowDown", color: "B", text: "", size: 1 },
    ]);
  });

  it("draws one marker per direction on a bar however many articles there are, without text", () => {
    const markers = judgmentMarkers(
      candles,
      [
        j("POSITIVE", "2026-11-05T01:00:00Z"),
        j("POSITIVE", "2026-11-05T02:00:00Z"),
        j("POSITIVE", "2026-11-05T03:00:00Z"),
        j("NEGATIVE", "2026-11-05T04:00:00Z"),
        j("NEGATIVE", "2026-11-04T04:00:00Z"),
        j("NEGATIVE", "2026-11-04T05:00:00Z"),
      ],
      "1d",
      palette,
    );
    expect(markers).toEqual([
      { time: "2026-11-04", position: "aboveBar", shape: "arrowDown", color: "B", text: "", size: 1 },
      { time: "2026-11-05", position: "belowBar", shape: "arrowUp", color: "R", text: "", size: 1 },
      { time: "2026-11-05", position: "aboveBar", shape: "arrowDown", color: "B", text: "", size: 1 },
    ]);
  });

  it("draws a bigger arrow when a direction has five or more articles on the bar", () => {
    const five = [1, 2, 3, 4, 5].map((h) => j("NEGATIVE", `2026-11-05T0${h}:00:00Z`));
    const markers = judgmentMarkers(candles, [...five, j("POSITIVE", "2026-11-05T06:00:00Z")], "1d", palette);
    expect(markers.map((m) => [m.shape, m.size])).toEqual([
      ["arrowUp", 1],
      ["arrowDown", 2],
    ]);
  });

  it("does not mark 중립 or 판단 보류, and drops articles published before the first candle", () => {
    const markers = judgmentMarkers(
      candles,
      [j("POSITIVE", "2026-10-01T00:00:00Z"), j("POSITIVE", "2026-11-06T02:00:00Z", { withheld: true }), j("NEUTRAL", "2026-11-06T03:00:00Z")],
      "1d",
      palette,
    );
    expect(markers).toEqual([]);
  });

  it("counts an article once: the latest judgment of the same articleId wins", () => {
    const markers = judgmentMarkers(
      candles,
      [
        j("POSITIVE", "2026-11-05T01:00:00Z", { articleId: "same", judgedAt: "2026-11-05T01:10:00Z" }),
        j("POSITIVE", "2026-11-05T01:00:00Z", { articleId: "same", judgedAt: "2026-11-05T01:20:00Z" }),
        j("NEGATIVE", "2026-11-06T01:00:00Z", { articleId: "flip", judgedAt: "2026-11-06T01:10:00Z" }),
        j("POSITIVE", "2026-11-06T01:00:00Z", { articleId: "flip", judgedAt: "2026-11-06T02:00:00Z" }),
      ],
      "1d",
      palette,
    );
    expect(markers.map((m) => [m.time, m.shape])).toEqual([
      ["2026-11-05", "arrowUp"],
      ["2026-11-06", "arrowUp"],
    ]);
  });

  describe("barJudgmentSummaries", () => {
    it("counts 호재, 악재, 중립 and 판단 보류 per bar by article", () => {
      const s = barJudgmentSummaries(
        candles,
        [
          j("POSITIVE", "2026-11-05T01:00:00Z"),
          j("POSITIVE", "2026-11-05T02:00:00Z", { articleId: "dup" }),
          j("POSITIVE", "2026-11-05T02:00:00Z", { articleId: "dup" }),
          j("NEGATIVE", "2026-11-05T03:00:00Z"),
          j("NEUTRAL", "2026-11-05T04:00:00Z"),
          j("NEGATIVE", "2026-11-05T05:00:00Z", { withheld: true }),
          j("POSITIVE", "2026-10-01T00:00:00Z"),
        ],
        "1d",
      );
      expect([...s.keys()]).toEqual(["2026-11-05"]);
      const bar = s.get("2026-11-05")!;
      expect({ positive: bar.positive, negative: bar.negative, neutral: bar.neutral, withheld: bar.withheld }).toEqual({ positive: 2, negative: 1, neutral: 1, withheld: 1 });
      expect(judgmentCountsText(bar)).toBe("호재 2 · 악재 1 · 중립 1 · 판단 보류 1");
      // 0건인 항목은 적지 않는다.
      expect(judgmentCountsText({ positive: 0, negative: 3, neutral: 0, withheld: 1 })).toBe("악재 3 · 판단 보류 1");
    });

    it("lists 호재·악재 titles by probability, at most three, and says how many are left", () => {
      const s = barJudgmentSummaries(
        candles,
        [
          j("POSITIVE", "2026-11-06T01:00:00Z", { title: "p60", probability: 0.6 }),
          j("NEGATIVE", "2026-11-06T02:00:00Z", { title: "n90", probability: 0.9 }),
          j("POSITIVE", "2026-11-06T03:00:00Z", { title: "p75", probability: 0.75 }),
          j("NEGATIVE", "2026-11-06T04:00:00Z", { title: "n70", probability: 0.7 }),
          j("POSITIVE", "2026-11-06T05:00:00Z", { title: "p65", probability: 0.65 }),
          j("NEUTRAL", "2026-11-06T06:00:00Z", { title: "neutral", probability: 0.99 }),
          j("POSITIVE", "2026-11-06T07:00:00Z", { title: "withheld", probability: 0.5, withheld: true }),
        ],
        "1d",
      );
      const bar = s.get("2026-11-06")!;
      expect(bar.headlines).toEqual([
        { verdict: "NEGATIVE", title: "n90", probability: 0.9 },
        { verdict: "POSITIVE", title: "p75", probability: 0.75 },
        { verdict: "NEGATIVE", title: "n70", probability: 0.7 },
      ]);
      expect(bar.more).toBe(2);
    });

    it("has no entry for bars without judgments and no 외 N건 when three or fewer", () => {
      const s = barJudgmentSummaries(candles, [j("NEUTRAL", "2026-11-04T01:00:00Z")], "1d");
      expect(s.has("2026-11-05")).toBe(false);
      expect(s.get("2026-11-04")).toMatchObject({ neutral: 1, headlines: [], more: 0 });
    });
  });
});

describe("chartJudgmentModel", () => {
  it("uses the chosen model, else the primary model, else the first model in the list", () => {
    expect(chartJudgmentModel(["jev", "ollama:qwen3:30b"], "ollama:qwen3:30b", "jev")).toBe("ollama:qwen3:30b");
    expect(chartJudgmentModel(["ollama:qwen3:30b", "jev"], "all", "jev")).toBe("jev");
    expect(chartJudgmentModel(["ollama:qwen3:30b", "jev"], "all", undefined)).toBe("ollama:qwen3:30b");
    expect(chartJudgmentModel(["ollama:qwen3:30b"], "all", null)).toBe("ollama:qwen3:30b");
    expect(chartJudgmentModel([], "all", null)).toBeNull();
  });
});

describe("judgmentsFromLabel", () => {
  const candles = [candle("2026-11-04T00:00:00Z", 1), candle("2026-11-05T00:00:00Z", 1), candle("2026-11-06T00:00:00Z", 1)];

  it("is null when the server did not say or when it covers the first bar on screen", () => {
    expect(judgmentsFromLabel(undefined, candles, "1d", "KR")).toBeNull();
    expect(judgmentsFromLabel(null, candles, "1d", "KR")).toBeNull();
    expect(judgmentsFromLabel("2026-11-04T00:00:00Z", candles, "1d", "KR")).toBeNull();
    expect(judgmentsFromLabel("2026-11-01T00:00:00Z", candles, "1d", "KR")).toBeNull();
    expect(judgmentsFromLabel("2026-11-05T03:00:00Z", [], "1d", "KR")).toBeNull();
  });

  it("gives the date when judgments start later than the first bar", () => {
    expect(judgmentsFromLabel("2026-11-05T03:00:00Z", candles, "1d", "KR")).toBe("2026-11-05");
    expect(judgmentsFromLabel("2026-11-05T14:30:00Z", candles, "1m", "KR")).toBe("11/05 23:30");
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

describe("judgmentRows", () => {
  const j = (articleId: string, modelId: string, verdict: CandleJudgment["verdict"], publishedAt: string, over: Partial<CandleJudgment> = {}): CandleJudgment => ({
    articleId,
    title: articleId,
    modelId,
    verdict,
    label: verdict,
    probability: 0.9,
    withheld: false,
    late: false,
    publishedAt,
    judgedAt: publishedAt,
    ...over,
  });

  it("puts one article on one row with its models side by side, newest first", () => {
    const rows = judgmentRows([
      j("a", "jev", "POSITIVE", "2026-11-27T01:00:00Z"),
      j("a", "ollama", "NEUTRAL", "2026-11-27T01:00:00Z"),
      j("b", "jev", "NEGATIVE", "2026-11-27T02:00:00Z"),
    ]);
    expect(rows.map((r) => [r.key, r.articles, Object.keys(r.byModel).sort()])).toEqual([
      ["b", 1, ["jev"]],
      ["a", 1, ["jev", "ollama"]],
    ]);
    expect(rows[1]!.byModel.ollama!.verdict).toBe("NEUTRAL");
  });

  it("folds same-day articles with the same title and the same verdicts into one row and counts them", () => {
    const filing = (id: string, at: string) => [j(id, "jev", "NEUTRAL", at, { title: "소유상황보고서" }), j(id, "ollama", "NEUTRAL", at, { title: "소유상황보고서" })];
    const rows = judgmentRows([
      ...filing("f1", "2026-11-27T03:00:00Z"),
      ...filing("f2", "2026-11-27T04:00:00Z"),
      ...filing("f3", "2026-11-27T05:00:00Z"),
      // 제목은 같아도 판정이 다르면 접지 않는다.
      j("f4", "jev", "NEGATIVE", "2026-11-27T06:00:00Z", { title: "소유상황보고서" }),
      j("f4", "ollama", "NEUTRAL", "2026-11-27T06:00:00Z", { title: "소유상황보고서" }),
    ]);
    expect(rows.map((r) => [r.key, r.articles, r.publishedAt, r.firstPublishedAt])).toEqual([
      ["f4", 1, "2026-11-27T06:00:00Z", "2026-11-27T06:00:00Z"],
      ["f3", 3, "2026-11-27T05:00:00Z", "2026-11-27T03:00:00Z"],
    ]);
  });

  it("keeps the latest judgment when a model judged the same article twice", () => {
    const rows = judgmentRows([
      j("a", "jev", "NEGATIVE", "2026-11-27T01:00:00Z", { judgedAt: "2026-11-27T01:10:00Z" }),
      j("a", "jev", "POSITIVE", "2026-11-27T01:00:00Z", { judgedAt: "2026-11-27T02:00:00Z" }),
    ]);
    expect(rows[0]!.byModel.jev!.verdict).toBe("POSITIVE");
  });
});
