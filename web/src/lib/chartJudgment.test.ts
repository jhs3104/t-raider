import { describe, expect, it } from "vitest";
import { createdNotice, directionText, directionTone, requestBlockedReason } from "./chartJudgment";

describe("directionTone", () => {
  it("colors up red and down blue, and mutes withheld", () => {
    expect(directionTone("UP", false)).toBe("up");
    expect(directionTone("DOWN", false)).toBe("down");
    expect(directionTone("NEUTRAL", false)).toBe("neutral");
    expect(directionTone("UP", true)).toBe("neutral");
  });
});

describe("directionText", () => {
  it("always uses words, and withheld replaces the direction", () => {
    expect(directionText("UP", false)).toBe("상승");
    expect(directionText("DOWN", false)).toBe("하락");
    expect(directionText("NEUTRAL", false)).toBe("중립");
    expect(directionText("UP", true)).toBe("판단 보류");
  });
});

describe("requestBlockedReason", () => {
  it("explains why the button is disabled", () => {
    expect(requestBlockedReason(true, false, true)).toBeNull();
    expect(requestBlockedReason(false, false, true)).toContain("OLLAMA_MODEL");
    expect(requestBlockedReason(true, true, true)).toContain("서버에 연결");
    expect(requestBlockedReason(true, false, false)).toContain("일봉");
  });
});

describe("createdNotice", () => {
  it("tells apart a new judgment and an existing one", () => {
    expect(createdNotice(true, "2026-11-06")).toContain("판정했습니다");
    expect(createdNotice(false, "2026-11-06")).toContain("이미 판정");
  });
});
