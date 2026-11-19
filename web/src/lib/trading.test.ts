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
