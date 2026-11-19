import { describe, expect, it } from "vitest";
import { defaultBacktestRange, equityPath, formatAgeSeconds, formatKrw, lossUsage, usageRatio } from "./trading";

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
