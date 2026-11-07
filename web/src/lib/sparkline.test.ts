import { describe, expect, it } from "vitest";
import { formatIndicatorChange, formatIndicatorValue, indicatorFootnote, indicatorTime, indicatorTone, seriesSpan, sparklinePath, trendSpan } from "./sparkline";

/** "M0,40 L50,0" → [[0, 40], [50, 0]] */
function coords(path: string): number[][] {
  return path
    .trim()
    .split(/\s*[ML]\s*/)
    .filter((s) => s.length > 0)
    .map((pair) => pair.split(",").map(Number));
}

describe("sparklinePath", () => {
  it("sparklineHandlesFlatAndShortSeries", () => {
    // 점이 없으면 그리지 않는다.
    expect(sparklinePath([], 100, 40)).toBe("");
    // 점 하나, 모두 같은 값: 가운데 수평선. 나눗셈이 0이 되어도 NaN이 나오지 않는다.
    expect(sparklinePath([5], 100, 40)).toBe("M0,20 L100,20");
    expect(sparklinePath([3, 3, 3], 100, 40)).toBe("M0,20 L100,20");
    expect(sparklinePath([3, 3, 3], 100, 40)).not.toContain("NaN");
  });

  it("starts with M and has one coordinate per point", () => {
    const path = sparklinePath([1, 4, 2, 3, 5], 200, 40);
    expect(path.startsWith("M")).toBe(true);
    expect(coords(path)).toHaveLength(5);
  });

  it("spreads points across the width and puts the high at the top and the low at the bottom", () => {
    expect(coords(sparklinePath([1, 3, 2], 100, 40))).toEqual([
      [0, 40],
      [50, 0],
      [100, 20],
    ]);
  });

  it("rounds coordinates to two decimals", () => {
    expect(sparklinePath([1, 2, 3, 4], 100, 30)).toBe("M0,30 L33.33,20 L66.67,10 L100,0");
  });
});

describe("formatIndicatorValue", () => {
  it("shows rates with three decimals and a percent sign", () => {
    expect(formatIndicatorValue(4.868, "%")).toBe("4.868%");
    expect(formatIndicatorValue(4.38, "%")).toBe("4.380%");
  });

  it("shows the won rate with two decimals and coins as whole won", () => {
    expect(formatIndicatorValue(1384.9, "원")).toBe("1,384.90원");
    expect(formatIndicatorValue(9999.5, "원")).toBe("9,999.50원");
    expect(formatIndicatorValue(133450000, "원")).toBe("133,450,000원");
    expect(formatIndicatorValue(10000, "원")).toBe("10,000원");
  });

  it("shows ETF dollars and index points with two decimals", () => {
    expect(formatIndicatorValue(518.4, "$")).toBe("$518.40");
    expect(formatIndicatorValue(3981.6, "pt")).toBe("3,981.60");
    expect(formatIndicatorValue(21.35, "pt")).toBe("21.35");
  });

  it("shows a dash when there is no value", () => {
    expect(formatIndicatorValue(null, "%")).toBe("—");
    expect(formatIndicatorValue(null, "원")).toBe("—");
  });
});

describe("formatIndicatorChange", () => {
  it("shows a rate change in percent points with three decimals", () => {
    expect(formatIndicatorChange(0.025, null, "%")).toBe("+0.025%p");
    expect(formatIndicatorChange(-0.01, null, "%")).toBe("-0.010%p");
  });

  it("shows the change and the change rate with signs", () => {
    expect(formatIndicatorChange(380.5, 0.0422, "$")).toBe("+380.50 +4.22%");
    expect(formatIndicatorChange(-6.2, -0.0118, "$")).toBe("-6.20 -1.18%");
    expect(formatIndicatorChange(33.2, 0.0084, "pt")).toBe("+33.20 +0.84%");
  });

  it("uses the same decimals as the won value", () => {
    expect(formatIndicatorChange(4.9, 0.0036, "원", 1384.9)).toBe("+4.90 +0.36%");
    expect(formatIndicatorChange(-1550000, -0.0115, "원", 133450000)).toBe("-1,550,000 -1.15%");
    // 코인 등락이 1만 원보다 작아도 값이 정수면 정수로 보인다.
    expect(formatIndicatorChange(3500, 0.0007, "원", 4850000)).toBe("+3,500 +0.07%");
  });

  it("shows whichever part is known and a dash when nothing is", () => {
    expect(formatIndicatorChange(33.2, null, "pt")).toBe("+33.20");
    expect(formatIndicatorChange(null, 0.0084, "pt")).toBe("+0.84%");
    expect(formatIndicatorChange(null, null, "$")).toBe("—");
    expect(formatIndicatorChange(null, null, "%")).toBe("—");
  });

  it("does not sign an unchanged value", () => {
    expect(formatIndicatorChange(0, 0, "pt")).toBe("0.00 0.00%");
    expect(formatIndicatorChange(0, null, "%")).toBe("0.000%p");
  });
});

describe("indicatorFootnote", () => {
  it("joins the source, the update unit and the substitution note", () => {
    expect(indicatorFootnote("토스증권", "INTRADAY", "QQQ ETF로 대신")).toBe("토스증권 · 분봉 · QQQ ETF로 대신");
    expect(indicatorFootnote("토스증권", "INTRADAY", null)).toBe("토스증권 · 분봉");
  });

  it("drops a part whose words are already shown", () => {
    expect(indicatorFootnote("FRED (일별)", "DAILY", "FRED 일별")).toBe("FRED (일별)");
    expect(indicatorFootnote("토스증권", "DAILY", "일별")).toBe("토스증권 · 일별");
    expect(indicatorFootnote("FRED (일별)", "DAILY", "FRED 일별 종가")).toBe("FRED (일별) · FRED 일별 종가");
  });

  it("names the period the trend line covers after the update unit", () => {
    expect(indicatorFootnote("토스증권", "INTRADAY", "QQQ ETF로 대신", "2시간")).toBe("토스증권 · 분봉 · 추세 2시간 · QQQ ETF로 대신");
    expect(indicatorFootnote("FRED (일별)", "DAILY", "FRED 일별", "42일")).toBe("FRED (일별) · 추세 42일");
    expect(indicatorFootnote("토스증권", "INTRADAY", null, null)).toBe("토스증권 · 분봉");
  });

  it("leaves out the update unit when there is no value", () => {
    expect(indicatorFootnote("조회 실패", null, "QQQ ETF로 대신")).toBe("조회 실패 · QQQ ETF로 대신");
  });
});

describe("indicatorTime", () => {
  // 2026-11-07T05:24Z = 11월 7일 14:24 (한국 시간)
  const now = new Date("2026-11-07T05:24:00Z");

  it("shows only the Korean clock for a value from today", () => {
    expect(indicatorTime("2026-11-07T05:20:00Z", now)).toBe("14:20");
    // 한국 날짜로 같은 날(11월 7일 06:00)
    expect(indicatorTime("2026-11-06T21:00:00Z", now)).toBe("06:00");
  });

  it("adds the Korean date for a value from an earlier day", () => {
    // 11월 6일 06:00 (한국 시간)
    expect(indicatorTime("2026-11-05T21:00:00Z", now)).toBe("11월 6일 06:00");
  });
});

describe("seriesSpan", () => {
  const now = new Date("2026-11-07T05:24:00Z");

  it("names the first and last point times and the point count", () => {
    const series = [
      { time: "2026-11-06T21:34:00Z", value: 1 },
      { time: "2026-11-07T00:00:00Z", value: 2 },
      { time: "2026-11-07T05:24:00Z", value: 3 },
    ];
    expect(seriesSpan(series, now)).toBe("06:34 ~ 14:24 · 점 3개");
  });

  it("keeps the date of an earlier day", () => {
    const series = [
      { time: "2026-10-08T21:00:00Z", value: 1 },
      { time: "2026-11-06T21:00:00Z", value: 2 },
    ];
    expect(seriesSpan(series, now)).toBe("10월 9일 06:00 ~ 06:00 · 점 2개");
  });

  it("is empty without points", () => {
    expect(seriesSpan([], now)).toBe("");
  });
});

describe("indicatorTone", () => {
  it("follows the sign of the change as shown", () => {
    expect(indicatorTone(33.2, 0.0084, "pt", 3981.6)).toBe("up");
    expect(indicatorTone(-6.2, -0.0118, "$", 518.4)).toBe("down");
    expect(indicatorTone(0.025, null, "%", 4.868)).toBe("up");
    expect(indicatorTone(-0.01, null, "%", 2.84)).toBe("down");
  });

  it("is neutral when the shown change rounds to zero", () => {
    // 글자는 "0.00 0.00%"(부호 없음)인데 색만 빨강이면 안 된다.
    expect(indicatorTone(0.00001, 0.0000001, "pt", 3981.6)).toBe("neutral");
    expect(indicatorTone(0.0004, null, "%", 4.38)).toBe("neutral");
    expect(indicatorTone(0.004, 0.0000012, "원", 133450000)).toBe("neutral");
    expect(indicatorTone(null, null, "$", 518.4)).toBe("neutral");
  });

  it("uses whichever shown part carries a sign", () => {
    // "-1,000 0.00%": 등락 폭에 부호가 있으므로 파랑.
    expect(indicatorTone(-1000, -0.0000075, "원", 133450000)).toBe("down");
    // "+0.84%"만 보이는 경우.
    expect(indicatorTone(null, 0.0084, "pt", 3981.6)).toBe("up");
  });

  it("agrees with the sign in the change text", () => {
    const cases: [number | null, number | null, string, number][] = [
      [0.00001, 0.0000001, "pt", 3981.6],
      [0.005, 0.0000013, "pt", 3981.6],
      [-0.0049, -0.0000012, "$", 518.4],
      [0.0005, null, "%", 4.38],
      [-0.0004, null, "%", 4.38],
      [0.49, 0.0000037, "원", 133450000],
      [0.5, 0.0000037, "원", 133450000],
      [0.004, 0.0000029, "원", 1384.9],
    ];
    for (const [change, rate, unit, value] of cases) {
      const text = formatIndicatorChange(change, rate, unit, value);
      const tone = indicatorTone(change, rate, unit, value);
      const shown = text.includes("+") ? "up" : /(^|\s)-/.test(text) ? "down" : "neutral";
      expect(tone, `${text}`).toBe(shown);
    }
  });
});

describe("trendSpan", () => {
  const at = (iso: string) => ({ time: iso, value: 1 });

  it("says nothing without two points", () => {
    expect(trendSpan([])).toBeNull();
    expect(trendSpan([at("2026-11-07T05:00:00Z")])).toBeNull();
    expect(trendSpan([at("2026-11-07T05:00:00Z"), at("2026-11-07T05:00:00Z")])).toBeNull();
  });

  it("counts minutes under an hour", () => {
    expect(trendSpan([at("2026-11-07T05:00:00Z"), at("2026-11-07T05:30:00Z")])).toBe("30분");
    // 반올림해서 60분이 되면 "1시간"
    expect(trendSpan([at("2026-11-07T05:00:00Z"), at("2026-11-07T05:59:40Z")])).toBe("1시간");
  });

  it("counts hours under two days, rounded", () => {
    // 토스 분봉 120개(1시간 59분), 시안 데이터(7시간 50분), 환율(24시간)
    expect(trendSpan([at("2026-11-07T03:00:00Z"), at("2026-11-07T04:59:00Z")])).toBe("2시간");
    expect(trendSpan([at("2026-11-06T21:34:00Z"), at("2026-11-07T05:24:00Z")])).toBe("8시간");
    expect(trendSpan([at("2026-11-06T05:00:00Z"), at("2026-11-07T05:00:00Z")])).toBe("24시간");
    expect(trendSpan([at("2026-11-05T06:00:00Z"), at("2026-11-07T05:00:00Z")])).toBe("47시간");
  });

  it("counts calendar days from two days", () => {
    expect(trendSpan([at("2026-11-05T05:00:00Z"), at("2026-11-07T05:00:00Z")])).toBe("2일");
    // FRED 30개 관측값은 달력으로 약 6주
    expect(trendSpan([at("2026-09-26T21:00:00Z"), at("2026-11-06T21:00:00Z")])).toBe("41일");
  });
});
