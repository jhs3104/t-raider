import { describe, expect, it } from "vitest";
import { applyClick, levelTitle, projectPrice, summaryParts, trendSegment } from "./levels";

describe("projectPrice", () => {
  it("extends the line through two points", () => {
    expect(projectPrice({ t: 0, p: 10 }, { t: 10, p: 20 }, 30)).toBe(40);
    expect(projectPrice({ t: 0, p: 10 }, { t: 10, p: 20 }, -10)).toBe(0);
  });
  it("has no answer for a vertical line", () => {
    expect(projectPrice({ t: 5, p: 10 }, { t: 5, p: 20 }, 9)).toBeNull();
  });
});

describe("trendSegment", () => {
  it("sorts the points and extends to the last bar", () => {
    const seg = trendSegment({ t: 10, p: 20 }, { t: 0, p: 10 }, 30);
    expect(seg).toEqual([
      { t: 0, p: 10 },
      { t: 10, p: 20 },
      { t: 30, p: 40 },
    ]);
  });
  it("does not extend when the last bar is not after the second point", () => {
    expect(trendSegment({ t: 0, p: 10 }, { t: 10, p: 20 }, 10)).toHaveLength(2);
    expect(trendSegment({ t: 0, p: 10 }, { t: 10, p: 20 }, 5)).toHaveLength(2);
  });
  it("returns nothing for same-time points", () => {
    expect(trendSegment({ t: 3, p: 1 }, { t: 3, p: 2 }, 9)).toEqual([]);
  });
});

describe("levelTitle", () => {
  it("writes kind, price and touch count", () => {
    expect(levelTitle({ kind: "RESISTANCE", price: 71200, touches: 3, firstTouch: "", lastTouch: "" }, "KR")).toBe("저항 71,200 · 3회");
    expect(levelTitle({ kind: "SUPPORT", price: 12.345, touches: 2, firstTouch: "", lastTouch: "" }, "US")).toBe("지지 12.35 · 2회");
  });
});

describe("summaryParts", () => {
  it("skips missing values", () => {
    expect(summaryParts(null, "KR")).toEqual([]);
    expect(summaryParts({ lastClose: 100, supportDistancePct: 2.34, resistanceDistancePct: null, atr: null, volumeRatio: 1.5 }, "KR")).toEqual([
      "가까운 지지까지 −2.3%",
      "거래량 20봉 평균의 1.5배",
    ]);
  });
});

describe("applyClick", () => {
  const a = { t: Date.parse("2026-11-01T00:00:00Z"), p: 100 };
  const b = { t: Date.parse("2026-11-05T00:00:00Z"), p: 110 };
  it("does nothing without a tool", () => {
    expect(applyClick(null, null, a)).toEqual({ pending: null, created: null });
  });
  it("creates a horizontal line from one click", () => {
    expect(applyClick("horizontal", null, a).created).toEqual({ kind: "HORIZONTAL", price: 100 });
  });
  it("holds the first trend click and creates on the second", () => {
    const first = applyClick("trend", null, a);
    expect(first).toEqual({ pending: a, created: null });
    expect(applyClick("trend", first.pending, b)).toEqual({
      pending: null,
      created: { kind: "TREND", from: { time: "2026-11-01T00:00:00.000Z", price: 100 }, to: { time: "2026-11-05T00:00:00.000Z", price: 110 } },
    });
  });
  it("ignores a second click on the same time and non-positive prices", () => {
    expect(applyClick("trend", a, { t: a.t, p: 120 })).toEqual({ pending: a, created: null });
    expect(applyClick("horizontal", null, { t: 1, p: -5 }).created).toBeNull();
  });
});
