import { describe, expect, it } from "vitest";
import { HEAT_CAP, NO_DATA_COLOR, heatColor, heatIntensity, heatTextColor } from "./heatColor";

function rgb(hex: string): number[] {
  return [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16));
}

describe("heatColor", () => {
  it("is grey with no color for missing data", () => {
    expect(heatColor(null)).toBe(NO_DATA_COLOR);
    expect(heatColor(undefined)).toBe(NO_DATA_COLOR);
    expect(heatColor(NaN)).toBe(NO_DATA_COLOR);
  });

  it("is neutral near zero, red for gains and blue for losses", () => {
    const [r0, g0, b0] = rgb(heatColor(0));
    expect(Math.abs(r0! - g0!)).toBeLessThan(12);
    expect(Math.abs(g0! - b0!)).toBeLessThan(12);
    const up = rgb(heatColor(0.02));
    const down = rgb(heatColor(-0.02));
    expect(up[0]!).toBeGreaterThan(up[2]!);
    expect(down[2]!).toBeGreaterThan(down[0]!);
  });

  it("gets more intense with size and stops at the cap", () => {
    expect(heatIntensity(0.015)).toBeCloseTo(0.5, 9);
    expect(heatIntensity(-HEAT_CAP)).toBe(1);
    expect(heatColor(0.03)).toBe(heatColor(0.2));
    expect(heatColor(-0.03)).toBe(heatColor(-0.5));
    expect(heatColor(0.03)).toBe("#f2606b");
    expect(heatColor(-0.03)).toBe("#5b8dff");
    expect(rgb(heatColor(0.01))[0]!).toBeLessThan(rgb(heatColor(0.02))[0]!);
  });

  it("picks a text color that stays readable on both ends", () => {
    for (const rate of [null, 0, 0.01, 0.03, -0.01, -0.03]) {
      expect(["#ffffff", "#0f1012", "#8f9197"]).toContain(heatTextColor(rate));
    }
    expect(heatTextColor(0)).toBe("#ffffff");
  });
});
