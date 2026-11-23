import { describe, expect, it } from "vitest";
import {
  defaultBacktestRange,
  equityPath,
  exitPolicyLabel,
  formatAgeSeconds,
  formatGapPct,
  levelGapPct,
  formatKrw,
  lossUsage,
  pathLabel,
  rejectionLabel,
  scanProgressText,
  selectionRuleText,
  topRejections,
  usageRatio,
} from "./trading";

describe("trading helpers", () => {
  it("clamps usage", () => {
    expect(usageRatio(3, 10)).toBe(0.3);
    expect(usageRatio(30, 10)).toBe(1);
    expect(usageRatio(1, 0)).toBe(0);
  });
  it("loss usage ignores gains", () => {
    expect(lossUsage({ realizedPnlKrw: 5000, dailyLossKrw: 100000 })).toBe(0);
    expect(lossUsage({ realizedPnlKrw: -50000, dailyLossKrw: 100000 })).toBe(0.5);
  });
  it("formats", () => {
    expect(formatKrw(-1234.4, true)).toBe("-1,234원");
    expect(formatKrw(0, true)).toBe("0원");
    expect(formatAgeSeconds(130)).toBe("2분 전");
  });
  it("range is 120 days", () => {
    expect(defaultBacktestRange(new Date("2026-11-20T03:00:00Z"))).toEqual({ from: "2026-07-23", to: "2026-11-20" });
  });
  it("equity path needs two points", () => {
    expect(equityPath([1], 100, 40)).toBeNull();
    expect(equityPath([0, 10], 100, 40)?.d).toMatch(/^M0\.0/);
  });
});

import { describeCriterion } from "./trading";

describe("describeCriterion", () => {
  it("handles each kind", () => {
    expect(describeCriterion({ id: "model_check_gate", title: "x", current: 0, target: 200, unit: "labels" }).valueText).toBe("0 건 / 200 건");
    expect(describeCriterion({ id: "paper_net_pnl", title: "x", current: -1700, target: 0, unit: "KRW" }).valueText).toBe("현재 -1,700 원 (기준: 0 초과)");
    expect(describeCriterion({ id: "judgment_net_excess_mean", title: "x", current: null, target: 0, unit: "%" }).kind).toBe("insufficient");
    expect(describeCriterion({ id: "user_switch", title: "x", current: null, target: null, unit: "manual" }).kind).toBe("manual");
    expect(describeCriterion({ id: "orders_without_record", title: "x", current: 0, target: 0, unit: "count" }).valueText).toBe("0 건 (기준: 0 건)");
  });
});

describe("selection helpers", () => {
  it("labels rejection reasons and leaves unknown ones alone", () => {
    expect(rejectionLabel("not_index_member")).toBe("지수 구성 종목이 아님");
    expect(rejectionLabel("limit:MAX_HOLDINGS")).toBe("한도에 막힘 (MAX_HOLDINGS)");
    expect(rejectionLabel("something_new")).toBe("something_new");
  });
  it("keeps the top reasons by count and sums the rest", () => {
    const r = topRejections({ a: 1, b: 5, c: 3, d: 2, e: 0 }, 2);
    expect(r.top).toEqual([["b", 5], ["c", 3]]);
    expect(r.restCount).toBe(3);
    expect(topRejections({}, 3)).toEqual({ top: [], restCount: 0 });
  });
  it("explains the rule per scope", () => {
    expect(selectionRuleText("INDEX_MEMBERS", 10)).toContain("최대 10개");
    expect(selectionRuleText("INDEX_MEMBERS", 10)).toContain("끝까지 관리");
    expect(selectionRuleText("WATCHLIST", 10)).toContain("관심 종목");
  });
});

describe("breakout and level exit helpers", () => {
  it("labels the two entry paths and keeps unknown ids", () => {
    expect(pathLabel("entry.breakout")).toContain("돌파");
    expect(pathLabel("entry.judgment_sma")).toContain("판정");
    expect(pathLabel("entry.future")).toBe("entry.future");
  });

  it("explains the new rejection reasons in Korean", () => {
    expect(rejectionLabel("no_breakout")).toContain("돌파");
    expect(rejectionLabel("not_enough_room")).toContain("손익비");
    expect(rejectionLabel("volume_too_low")).toContain("거래량");
    expect(rejectionLabel("breakout_already_used")).toBe("이미 쓴 돌파 신호");
    expect(rejectionLabel("judgment_already_used")).toBe("이미 쓴 판정");
  });

  it("says whether the scan is done", () => {
    expect(scanProgressText({ finished: true, scanned: 30, total: 30, hits: 3 })).toBe("훑기 끝 · 30/30종목 · 신호 3");
    expect(scanProgressText({ finished: false, scanned: 20, total: 30, hits: 1 })).toContain("훑는 중");
  });

  it("names the exit policy of a position", () => {
    expect(exitPolicyLabel({ exitPolicy: "FIXED", trailing: false })).toBe("고정 손절·익절");
    expect(exitPolicyLabel({ exitPolicy: "LEVEL", trailing: false })).toBe("지지선 손절");
    expect(exitPolicyLabel({ exitPolicy: "LEVEL", trailing: true })).toBe("추적 손절 중");
  });

  it("gap to a level is relative to the last price", () => {
    expect(levelGapPct(110, 100)).toBeCloseTo(10);
    expect(levelGapPct(95, 100)).toBeCloseTo(-5);
    expect(levelGapPct(null, 100)).toBeNull();
    expect(levelGapPct(100, null)).toBeNull();
    expect(levelGapPct(100, 0)).toBeNull();
    expect(formatGapPct(10)).toBe("+10.0%");
    expect(formatGapPct(-4.84)).toBe("-4.8%");
  });
});
