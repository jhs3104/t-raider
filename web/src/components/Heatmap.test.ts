import { describe, expect, it } from "vitest";
import { cellLabel } from "./Heatmap";

const item = (symbol: string, name: string) => ({ symbol, name, weight: 1, changeRate: 0.01 });

describe("cellLabel", () => {
  it("hides labels in tiny cells", () => {
    expect(cellLabel(item("AAPL", "Apple Inc"), 20, 30, "US")).toBeNull();
    expect(cellLabel(item("AAPL", "Apple Inc"), 80, 12, "US")).toBeNull();
  });

  it("uses the name when it fits and the ticker for US when it does not", () => {
    expect(cellLabel(item("AAPL", "Apple Inc"), 200, 120, "US")?.text).toBe("Apple Inc");
    expect(cellLabel(item("ABT", "Abbott Laboratories Holdings"), 50, 40, "US")?.text).toBe("ABT");
  });

  it("never falls back to a numeric code for Korean stocks", () => {
    expect(cellLabel(item("005930", "삼성전자우선주보통주"), 60, 40, "KR")?.text).toBe("삼성전자우선주보통주");
    expect(cellLabel(item("005930", "삼성전자우선주보통주"), 36, 40, "KR")).toBeNull();
  });
});
