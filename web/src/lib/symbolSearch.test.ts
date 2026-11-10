import { describe, expect, it } from "vitest";
import { pickSymbol } from "./symbolSearch";

const hynix = { symbol: "000660", market: "KR" as const, name: "SK하이닉스", exchange: "KOSPI" };
const samsung = { symbol: "005930", market: "KR" as const, name: "삼성전자", exchange: "KOSPI" };

describe("pickSymbol", () => {
  it("이름으로 찾은 목록에서 고른 줄을 연다", () => {
    expect(pickSymbol("하이닉스", [hynix], 0)).toBe("000660");
    expect(pickSymbol("삼성", [samsung, hynix], 1)).toBe("000660");
  });

  it("고른 줄이 범위를 벗어나면 첫 줄", () => {
    expect(pickSymbol("삼성", [samsung], 5)).toBe("005930");
  });

  it("목록이 없으면 코드 모양일 때만 그대로 연다", () => {
    expect(pickSymbol(" nvda ", [], 0)).toBe("NVDA");
    expect(pickSymbol("005930", [], 0)).toBe("005930");
    expect(pickSymbol("하이닉스", [], 0)).toBeNull();
    expect(pickSymbol("   ", [], 0)).toBeNull();
  });
});
