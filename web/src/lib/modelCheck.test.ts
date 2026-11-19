import { describe, expect, it } from "vitest";
import { bumpStatus, cellIntensity, modelLabel, pairKey, progressRatio, progressText, shortcutFor } from "./modelCheck";

describe("shortcutFor", () => {
  it("maps the number keys to labels", () => {
    expect(shortcutFor({ key: "1" })).toEqual({ type: "label", value: "POSITIVE" });
    expect(shortcutFor({ key: "2" })).toEqual({ type: "label", value: "NEGATIVE" });
    expect(shortcutFor({ key: "3" })).toEqual({ type: "label", value: "NEUTRAL" });
  });
  it("maps space to skip and u to undo", () => {
    expect(shortcutFor({ key: " " })).toEqual({ type: "skip" });
    expect(shortcutFor({ key: "u" })).toEqual({ type: "undo" });
    expect(shortcutFor({ key: "U" })).toEqual({ type: "undo" });
  });
  it("ignores other keys and modified keys", () => {
    expect(shortcutFor({ key: "4" })).toBeNull();
    expect(shortcutFor({ key: "Enter" })).toBeNull();
    expect(shortcutFor({ key: "1", metaKey: true })).toBeNull();
    expect(shortcutFor({ key: "u", ctrlKey: true })).toBeNull();
  });
});

describe("progress", () => {
  it("writes both markets", () => {
    expect(progressText({ labeledKr: 37, labeledUs: 12, targetPerMarket: 100 })).toBe("국내 37/100 · 미국 12/100");
  });
  it("caps the ratio at 1", () => {
    expect(progressRatio(50, 100)).toBe(0.5);
    expect(progressRatio(130, 100)).toBe(1);
    expect(progressRatio(0, 0)).toBe(1);
  });
  it("bumps one market and recomputes done", () => {
    const s = { labeledKr: 99, labeledUs: 100, targetPerMarket: 100, done: false };
    const up = bumpStatus(s, "KR", 1);
    expect(up.labeledKr).toBe(100);
    expect(up.done).toBe(true);
    expect(bumpStatus(up, "KR", -1).done).toBe(false);
    expect(bumpStatus({ ...s, labeledKr: 0 }, "KR", -1).labeledKr).toBe(0);
  });
});

describe("helpers", () => {
  it("builds a stable pair key", () => {
    expect(pairKey("a", null, "US")).toBe("a||US");
    expect(pairKey("a", "NVDA", "US")).toBe("a|NVDA|US");
  });
  it("labels a model with its prompt version", () => {
    expect(modelLabel({ modelId: "jev", promptVersion: "v1" })).toBe("jev · v1");
    expect(modelLabel({ modelId: "jev", promptVersion: "" })).toBe("jev");
  });
  it("scales confusion cells by row total", () => {
    expect(cellIntensity(5, 10)).toBe(0.3);
    expect(cellIntensity(0, 0)).toBe(0);
  });
});
