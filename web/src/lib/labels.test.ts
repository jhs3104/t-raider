import { describe, expect, it } from "vitest";
import { exchangeLabel } from "./labels";

describe("exchangeLabel", () => {
  it("names the exchange", () => {
    expect(exchangeLabel("KOSPI", "KR")).toBe("코스피");
    expect(exchangeLabel("KOSDAQ", "KR")).toBe("코스닥");
    expect(exchangeLabel("NASDAQ", "US")).toBe("나스닥");
    expect(exchangeLabel("NYSE", "US")).toBe("NYSE");
    expect(exchangeLabel("AMEX", "US")).toBe("AMEX");
  });

  it("falls back to the market when the exchange is unknown", () => {
    expect(exchangeLabel(null, "KR")).toBe("국내");
    expect(exchangeLabel(undefined, "US")).toBe("미국");
    expect(exchangeLabel("OTC", "US")).toBe("미국");
  });
});
