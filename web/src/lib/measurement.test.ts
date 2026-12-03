import { describe, expect, it } from "vitest";
import type { RollingRun, SignalKindScore } from "../api/types";
import {
  axisTicks,
  formatElapsed,
  formatKrwShort,
  niceCeil,
  formatPct,
  intervalDomain,
  intervalTone,
  measurementReasonLabel,
  pairSignalKinds,
  positionPct,
  positiveWindowsNeeded,
  rollingCriteria,
  signalCriteria,
  signalKindLabel,
  windowBars,
} from "./measurement";

function kind(over: Partial<SignalKindScore> = {}): SignalKindScore {
  return {
    kind: "BREAKOUT",
    ruleId: "entry.breakout",
    marketTrendGate: false,
    signals: 490,
    days: 259,
    meanExcessOverMembersPct: -0.61,
    ci95LowerPct: -1.52,
    ci95UpperPct: 0.3,
    firstHalfMeanPct: -0.17,
    secondHalfMeanPct: -1.19,
    minSignals: 300,
    passed: false,
    detected: 598,
    overlapping: 16,
    notEntered: { not_enough_room: 82 },
    notEnteredTotal: 82,
    trendGateBlocked: {},
    trendGateBlockedTotal: 0,
    unfinished: 10,
    unscored: 0,
    exitRules: {},
    scored: [],
    scoredTruncated: false,
    ...over,
  };
}

function run(over: Partial<RollingRun> = {}): RollingRun {
  return {
    marketTrendGate: false,
    windowCount: 87,
    positiveWindows: 32,
    medianNetPnlKrw: -46567.17,
    medianMaxDrawdownKrw: 157648.6,
    drawdownLimitKrw: 150000,
    medianPositive: false,
    mostlyPositive: false,
    drawdownWithinLimit: false,
    passed: false,
    windows: [],
    ...over,
  };
}

describe("formatPct", () => {
  it("퍼센트 단위 값에 부호와 %를 붙인다", () => {
    expect(formatPct(-0.609762)).toBe("-0.61%");
    expect(formatPct(0.300144)).toBe("+0.30%");
    expect(formatPct(0)).toBe("0.00%");
  });
  it("반올림해서 0이면 부호를 떼고, 없으면 대시", () => {
    expect(formatPct(-0.001)).toBe("0.00%");
    expect(formatPct(null)).toBe("—");
    expect(formatPct(undefined)).toBe("—");
  });
});

describe("signalCriteria", () => {
  it("넷 중 어느 기준이 미달인지 낱낱이 보인다", () => {
    const c = signalCriteria(kind());
    expect(c.map((x) => x.id)).toEqual(["samples", "mean", "ciLower", "halves"]);
    expect(c.map((x) => x.met)).toEqual([true, false, false, false]);
  });
  it("표본이 모자라면 표본 기준만 미달일 수 있다", () => {
    const c = signalCriteria(kind({ signals: 126, meanExcessOverMembersPct: 0.4, ci95LowerPct: 0.1, firstHalfMeanPct: 0.2, secondHalfMeanPct: 0.5 }));
    expect(c.filter((x) => !x.met).map((x) => x.id)).toEqual(["samples"]);
  });
  it("앞뒤 절반은 둘 다 0보다 커야 충족", () => {
    expect(signalCriteria(kind({ firstHalfMeanPct: 0.32, secondHalfMeanPct: -0.45 }))[3]!.met).toBe(false);
    expect(signalCriteria(kind({ firstHalfMeanPct: 0.32, secondHalfMeanPct: 0.01 }))[3]!.met).toBe(true);
  });
  it("값이 없으면(신호 없음) 미달이다. 0은 0보다 크지 않다", () => {
    const c = signalCriteria(kind({ signals: 0, meanExcessOverMembersPct: null, ci95LowerPct: null, ci95UpperPct: null, firstHalfMeanPct: null, secondHalfMeanPct: null }));
    expect(c.every((x) => !x.met)).toBe(true);
    expect(signalCriteria(kind({ meanExcessOverMembersPct: 0 }))[1]!.met).toBe(false);
  });
  it("서버의 minSignals를 기준으로 쓴다", () => {
    expect(signalCriteria(kind({ signals: 250, minSignals: 200 }))[0]!.met).toBe(true);
  });
});

describe("pairSignalKinds", () => {
  it("종류마다 관문 끔·켬을 짝짓고 돌파·눌림목·반등 순서로 둔다", () => {
    const rows = pairSignalKinds([
      kind({ kind: "REBOUND", ruleId: "entry.rebound", marketTrendGate: true }),
      kind({ kind: "BREAKOUT", marketTrendGate: true }),
      kind({ kind: "BREAKOUT" }),
      kind({ kind: "PULLBACK", ruleId: "entry.pullback" }),
    ]);
    expect(rows.map((r) => r.kind)).toEqual(["BREAKOUT", "PULLBACK", "REBOUND"]);
    expect(rows[0]!.off?.marketTrendGate).toBe(false);
    expect(rows[0]!.on?.marketTrendGate).toBe(true);
    expect(rows[1]!.on).toBeNull();
    expect(rows[2]!.off).toBeNull();
  });
  it("모르는 종류는 뒤에 둔다", () => {
    const rows = pairSignalKinds([kind({ kind: "NEW_ONE", ruleId: "entry.new" }), kind()]);
    expect(rows.map((r) => r.kind)).toEqual(["BREAKOUT", "NEW_ONE"]);
  });
});

describe("intervalDomain / positionPct / axisTicks", () => {
  it("0을 늘 넣고 눈금 단위로 바깥으로 맞춘다", () => {
    const d = intervalDomain([-1.52, 0.3, -2.27, 2.08, -0.84]);
    expect(d.min).toBeLessThanOrEqual(-2.27);
    expect(d.max).toBeGreaterThanOrEqual(2.08);
    expect(d.min % d.step).toBeCloseTo(0);
    expect(d.max % d.step).toBeCloseTo(0);
    expect(axisTicks(d)).toContain(0);
  });
  it("모두 음수여도 0이 범위 안에 있다", () => {
    const d = intervalDomain([-0.84, -0.26]);
    expect(d.max).toBeGreaterThanOrEqual(0);
    expect(positionPct(0, d)).toBeLessThanOrEqual(100);
  });
  it("값이 없으면 -1 ~ +1 기본 범위", () => {
    const d = intervalDomain([null, undefined]);
    expect(d.min).toBe(-1);
    expect(d.max).toBe(1);
  });
  it("위치는 범위 안에서 0~100%", () => {
    const d = { min: -2, max: 2, step: 1 };
    expect(positionPct(-2, d)).toBe(0);
    expect(positionPct(0, d)).toBe(50);
    expect(positionPct(2, d)).toBe(100);
    expect(positionPct(5, d)).toBe(100);
    expect(axisTicks(d)).toEqual([-2, -1, 0, 1, 2]);
  });
  it("눈금은 너무 많지 않다", () => {
    const d = intervalDomain([-13.4, 9.2]);
    expect(axisTicks(d).length).toBeLessThanOrEqual(8);
  });
});

describe("intervalTone", () => {
  it("신뢰구간이 0을 걸치면 중립, 모두 위면 up, 모두 아래면 down", () => {
    expect(intervalTone(-1.52, 0.3)).toBe("neutral");
    expect(intervalTone(0.1, 0.8)).toBe("up");
    expect(intervalTone(-0.59, -0.1)).toBe("down");
    expect(intervalTone(null, 0.3)).toBe("neutral");
  });
});

describe("rolling", () => {
  it("2/3 이상에 필요한 플러스 창 수", () => {
    expect(positiveWindowsNeeded(87)).toBe(58);
    expect(positiveWindowsNeeded(10)).toBe(7);
    expect(positiveWindowsNeeded(3)).toBe(2);
    expect(positiveWindowsNeeded(0)).toBe(0);
  });
  it("기준 셋은 서버가 낸 판정을 그대로 쓴다", () => {
    const c = rollingCriteria(run({ drawdownWithinLimit: true, medianMaxDrawdownKrw: 134259 }));
    expect(c.map((x) => x.id)).toEqual(["mostlyPositive", "medianPositive", "drawdownWithinLimit"]);
    expect(c.map((x) => x.met)).toEqual([false, false, true]);
    expect(c[0]!.value).toBe("32 / 87창 (58 이상)");
  });
  it("창 막대: 플러스는 0선 위 up, 마이너스는 아래 down, 같은 높이 기준", () => {
    const bars = windowBars([100, -50, 0], 30, 20, 100);
    expect(bars).toHaveLength(3);
    expect(bars[0]).toMatchObject({ tone: "up", y: 0, height: 10 });
    expect(bars[1]).toMatchObject({ tone: "down", y: 10, height: 5 });
    expect(bars[2]!.tone).toBe("neutral");
    expect(bars[1]!.x).toBeCloseTo(10);
  });
});

describe("labels", () => {
  it("신호 종류와 사유를 화면 말로", () => {
    expect(signalKindLabel("BREAKOUT")).toBe("돌파");
    expect(signalKindLabel("PULLBACK")).toBe("눌림목");
    expect(signalKindLabel("REBOUND")).toBe("반등");
    expect(signalKindLabel("X")).toBe("X");
    expect(measurementReasonLabel("market_trend_down")).toContain("60일");
    expect(measurementReasonLabel("not_enough_room")).toContain("손익비");
    expect(measurementReasonLabel("unknown_reason")).toBe("unknown_reason");
  });
});

describe("formatElapsed", () => {
  it("1분 아래는 초, 넘으면 분과 두 자리 초", () => {
    expect(formatElapsed(0)).toBe("0초");
    expect(formatElapsed(45.9)).toBe("45초");
    expect(formatElapsed(185)).toBe("3분 05초");
    expect(formatElapsed(-3)).toBe("0초");
  });
});

describe("strip scale", () => {
  it("눈금 끝을 1·2·2.5·5 x 10^n으로 올린다", () => {
    expect(niceCeil(665_997)).toBe(700_000);
    expect(niceCeil(120_000)).toBe(150_000);
    expect(niceCeil(1_000)).toBe(1_000);
    expect(niceCeil(0)).toBe(0);
  });
  it("만원 단위 짧은 금액", () => {
    expect(formatKrwShort(700_000, true)).toBe("+70만원");
    expect(formatKrwShort(-700_000, true)).toBe("-70만원");
    expect(formatKrwShort(150_000)).toBe("15만원");
    expect(formatKrwShort(5_000, true)).toBe("+5,000원");
  });
});
