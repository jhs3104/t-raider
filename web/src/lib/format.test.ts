import { describe, expect, it } from "vitest";
import {
  formatChange,
  formatChangeRate,
  formatDateTime,
  formatKrwEquivalent,
  formatPrice,
  formatNumber,
  formatRatio,
  formatRelativeTime,
  verdictTone,
} from "./format";

describe("formatChangeRate", () => {
  it("adds a plus sign and two decimals to a rising rate", () => {
    expect(formatChangeRate(0.0084)).toBe("+0.84%");
  });

  it("keeps the minus sign of a falling rate", () => {
    expect(formatChangeRate(-0.0112)).toBe("-1.12%");
  });

  it("shows a dash when the rate is missing", () => {
    expect(formatChangeRate(null)).toBe("—");
  });

  it("shows zero without a sign", () => {
    expect(formatChangeRate(0)).toBe("0.00%");
  });

  it("does not print negative zero after rounding", () => {
    expect(formatChangeRate(-0.00001)).toBe("0.00%");
  });
});

describe("formatRelativeTime", () => {
  const now = new Date("2026-11-07T00:42:00Z");

  it("counts minutes within the hour", () => {
    expect(formatRelativeTime("2026-11-07T00:32:00Z", now)).toBe("10분 전");
  });

  it("counts hours within the day", () => {
    expect(formatRelativeTime("2026-11-06T22:42:00Z", now)).toBe("2시간 전");
  });

  it("shows the Korean date and time once a day has passed", () => {
    // 2026-11-06T00:42Z = 11월 6일 09:42 (한국 시간)
    expect(formatRelativeTime("2026-11-06T00:42:00Z", now)).toBe("11월 6일 09:42");
  });

  it("says 방금 for less than a minute or a time slightly in the future", () => {
    expect(formatRelativeTime("2026-11-07T00:41:30Z", now)).toBe("방금");
    expect(formatRelativeTime("2026-11-07T00:43:00Z", now)).toBe("방금");
  });
});

describe("verdictTone", () => {
  it("maps 호재 to up, 악재 to down, 중립 to neutral", () => {
    expect(verdictTone("POSITIVE")).toBe("up");
    expect(verdictTone("NEGATIVE")).toBe("down");
    expect(verdictTone("NEUTRAL")).toBe("neutral");
  });

  it("treats a withheld judgment and a missing one as neutral", () => {
    expect(verdictTone("POSITIVE", true)).toBe("neutral");
    expect(verdictTone(null)).toBe("neutral");
  });
});

describe("number helpers", () => {
  it("groups thousands with fixed decimals", () => {
    expect(formatNumber(22104.3, 2)).toBe("22,104.30");
    expect(formatNumber(null, 2)).toBe("—");
  });

  it("signs a change value", () => {
    expect(formatChange(33.2, 2)).toBe("+33.20");
    expect(formatChange(-251.2, 2)).toBe("-251.20");
    expect(formatChange(null, 2)).toBe("—");
  });

  it("prints a change rate with the requested digits and no negative zero", () => {
    expect(formatChangeRate(0.126, 0)).toBe("+13%");
    expect(formatChangeRate(-0.001, 0)).toBe("0%");
  });

  it("prints a ratio as a percentage with one decimal", () => {
    expect(formatRatio(0.625)).toBe("62.5%");
    expect(formatRatio(null)).toBe("—");
  });

  it("formats the board time in Korean with the weekday", () => {
    expect(formatDateTime("2026-11-06T00:42:00Z")).toBe("11월 6일 (금) 09:42");
  });
});

describe("formatPrice / formatKrwEquivalent", () => {
  it("writes KR prices in won and US prices in dollars", () => {
    expect(formatPrice(74200, "KR")).toBe("74,200원");
    expect(formatPrice(182.34, "US")).toBe("$182.34");
  });

  it("adds the won equivalent only when a rate exists", () => {
    expect(formatKrwEquivalent(182.34, 1393.6)).toBe("≈ 254,109원");
    expect(formatKrwEquivalent(182.34, null)).toBeNull();
    expect(formatKrwEquivalent(182.34, 0)).toBeNull();
  });
});
