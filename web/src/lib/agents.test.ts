import { describe, expect, it } from "vitest";
import { sampleAgentFlow, sampleAgentMessages } from "../api/sample";
import { detailTags, flowStages, formatExcess, formatHits, formatLatency, isRejectedRateHigh, messageLabel, moodNumbers } from "./agents";

const now = new Date("2026-11-24T01:00:00Z");

describe("agent helpers", () => {
  it("labels stored values with glossary words and tones", () => {
    expect(messageLabel("buy")).toEqual({ text: "매수 의견", tone: "up" });
    expect(messageLabel("risk_off")).toEqual({ text: "위험 회피", tone: "down" });
    expect(messageLabel("positive").text).toBe("호재");
    expect(messageLabel("mystery")).toEqual({ text: "mystery", tone: "neutral" });
  });

  it("warns only above 5% rejected", () => {
    expect(isRejectedRateHigh(0.05)).toBe(false);
    expect(isRejectedRateHigh(0.0501)).toBe(true);
    expect(isRejectedRateHigh(null)).toBe(false);
  });

  it("formats latency, excess and hits", () => {
    expect(formatLatency(420)).toBe("420ms");
    expect(formatLatency(2140)).toBe("2.1초");
    expect(formatLatency(null)).toBe("—");
    expect(formatExcess(0.0123)).toBe("+1.23%p");
    expect(formatExcess(-0.0008)).toBe("-0.08%p");
    expect(formatExcess(0.00001)).toBe("0.00%p");
    expect(formatHits(3, 5)).toBe("3/5");
    expect(formatHits(0, 0)).toBe("—");
  });

  it("reads detail enums and mood numbers defensively", () => {
    expect(detailTags({ category: "contract", materiality: "high" })).toEqual(["계약", "중요도 높음"]);
    expect(detailTags({ basis: ["news", 3, "chart"] })).toEqual(["근거: 뉴스", "근거: 차트"]);
    expect(detailTags({ llm: { drivers: ["fx"] } })).toEqual(["환율"]);
    expect(moodNumbers({ numericScore: "x", llmState: "risk_on" })).toEqual({ numericScore: null, numericState: null, llmState: "risk_on", combinedScore: null });
  });

  it("orders an opinion flow from article to order", () => {
    const opinion = sampleAgentMessages("TRADE_OPINION", now)[0]!;
    const stages = flowStages(sampleAgentFlow(opinion.id, now));
    expect(stages.map((s) => s.key)).toEqual(["articles", "judgments", "mood", "opinion", "orders"]);
    expect(stages.map((s) => s.kind)).toEqual(["fact", "ai", "ai", "ai", "fact"]);
  });

  it("keeps an empty order stage for an opinion so the absence is visible", () => {
    const withheld = sampleAgentMessages("TRADE_OPINION", now)[1]!;
    const stages = flowStages(sampleAgentFlow(withheld.id, now));
    const last = stages[stages.length - 1]!;
    expect(last.key).toBe("orders");
    expect(last.key === "orders" && last.orders.length).toBe(0);
  });

  it("puts a mood flow's indicators before the mood and opinions after", () => {
    const mood = sampleAgentMessages("MARKET_MOOD", now)[0]!;
    expect(flowStages(sampleAgentFlow(mood.id, now)).map((s) => s.key)).toEqual(["indicators", "mood", "opinion", "orders"]);
  });
});
