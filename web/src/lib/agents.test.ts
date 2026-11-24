import { describe, expect, it } from "vitest";
import { SAMPLE_AGENT_IDS as ID, sampleAgentAccuracy, sampleAgentFlow, sampleAgentMessages } from "../api/sample";
import type { AgentMessage, DeliberationFlow, DeliberationPairRow } from "../api/types";
import {
  AGENT_LABEL,
  AGENT_ORDER,
  VARIANT_LABEL,
  challengeLabel,
  detailTags,
  flowStages,
  followUpView,
  formatExcess,
  formatHits,
  formatLatency,
  formatSignedP,
  groupPairRows,
  isDeliberationEmpty,
  isRejectedRateHigh,
  messageLabel,
  moodNumbers,
  pairRowLabel,
  probabilityPath,
  requestLabel,
  reviewDetails,
} from "./agents";

const now = new Date("2026-11-24T01:00:00Z");
const byId = (id: string): AgentMessage => sampleAgentMessages(undefined, now).find((m) => m.id === id)!;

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

  it("reads the opinion-v3 basis object as on/off flags in a fixed order", () => {
    expect(detailTags({ basis: { chart: true, news: true, disclosure: false, mood: "yes", holding: false } })).toEqual(["근거: 뉴스", "근거: 차트"]);
    expect(detailTags({ basis: {} })).toEqual([]);
  });

  it("orders an opinion flow from article to order", () => {
    const stages = flowStages(sampleAgentFlow(ID.opinion1, now));
    expect(stages.map((s) => s.key)).toEqual(["articles", "judgments", "mood", "opinion", "orders"]);
    expect(stages.map((s) => s.kind)).toEqual(["fact", "ai", "ai", "ai", "fact"]);
  });

  it("keeps an empty order stage for an opinion so the absence is visible", () => {
    const stages = flowStages(sampleAgentFlow(byId(ID.opinion2).id, now));
    const last = stages[stages.length - 1]!;
    expect(last.key).toBe("orders");
    expect(last.key === "orders" && last.orders.length).toBe(0);
  });

  it("puts a mood flow's indicators before the mood and opinions after", () => {
    expect(flowStages(sampleAgentFlow(ID.mood1, now)).map((s) => s.key)).toEqual(["indicators", "mood", "opinion", "orders"]);
  });
});

describe("deliberation (ADR-0022)", () => {
  const flowOf = (id: string): DeliberationFlow => sampleAgentFlow(id, now).deliberation!;

  it("names the review agent and lists it after the opinion agent", () => {
    expect(AGENT_LABEL.OPINION_REVIEW).toBe("검토 에이전트");
    expect(AGENT_ORDER.indexOf("OPINION_REVIEW")).toBe(AGENT_ORDER.indexOf("TRADE_OPINION") + 1);
    expect(VARIANT_LABEL.draft).toBe("초안");
    expect(messageLabel("challenge").text).toBe("반박 있음");
    expect(messageLabel("none").text).toBe("반박 없음");
  });

  it("labels challenge and request codes, keeping unknown codes as they are", () => {
    expect(challengeLabel("MOOD_AGAINST")).toBe("분위기가 반대");
    expect(challengeLabel("CHART_EXTENDED")).toBe("이동평균에서 멀어짐·저항선 가까움");
    expect(challengeLabel("NEW_CODE")).toBe("NEW_CODE");
    expect(requestLabel("LONGER_CHART")).toBe("60일 차트");
    expect(requestLabel("DISCLOSURE_CHECK")).toBe("공시 판정 되묻기");
  });

  it("reads review details, dropping NONE and wrong types", () => {
    expect(reviewDetails({ challenges: ["NONE"], requests: [], probabilityAdjustment: 0 })).toEqual({ challenges: [], requests: [], adjustment: 0 });
    expect(reviewDetails({ challenges: ["MOOD_AGAINST", 1], requests: "LONGER_CHART", probabilityAdjustment: "x" })).toEqual({ challenges: ["MOOD_AGAINST"], requests: [], adjustment: null });
  });

  it("formats signed probability changes", () => {
    expect(formatSignedP(-0.1)).toBe("-0.10");
    expect(formatSignedP(0.07)).toBe("+0.07");
    expect(formatSignedP(0.0001)).toBe("0.00");
    expect(formatSignedP(null)).toBe("—");
  });

  it("traces the probability from draft through the review's suggestion to the final", () => {
    const path = probabilityPath(flowOf(ID.final1));
    expect(path.points.map((p) => [p.label, p.p])).toEqual([
      ["초안", 0.81],
      ["검토 제안", 0.71],
      ["최종", 0.74],
    ]);
    expect(path.change).toBeCloseTo(-0.07, 6);
  });

  it("leaves out the suggestion when there is no review step", () => {
    const d = flowOf(ID.final1);
    const path = probabilityPath({ ...d, steps: d.steps.filter((m) => m.step !== "REVIEW") });
    expect(path.points.map((p) => p.key)).toEqual(["draft", "final"]);
  });

  it("shows a closed deliberation without a final and without a change", () => {
    const d = flowOf(ID.draft3);
    expect(d.complete).toBe(false);
    const path = probabilityPath(d);
    expect(path.points.at(-1)).toEqual({ key: "final", label: "최종", p: null });
    expect(path.change).toBeNull();
  });

  it("puts every step of a deliberation and its one-shot opinion into one opinion stage", () => {
    for (const id of [ID.draft1, ID.review1, ID.final1, ID.oneShot1]) {
      const stages = flowStages(sampleAgentFlow(id, now));
      expect(stages.map((s) => s.key)).toEqual(["articles", "judgments", "mood", "opinion", "orders"]);
      const opinion = stages.find((s) => s.key === "opinion")!;
      expect(opinion.key === "opinion" && opinion.deliberation?.id).toBe(ID.delib1);
      // 단계는 협의 줄 안에서만 그리고 따로 늘어놓지 않는다.
      expect(opinion.key === "opinion" && opinion.messages).toEqual([]);
    }
  });

  it("marks the copied final and leaves follow-up empty", () => {
    const d = flowOf(ID.review2);
    expect(d.steps.find((m) => m.step === "FINAL")!.copiedFromDraft).toBe(true);
    expect(d.followUp).toBeNull();
    expect(d.oneShot).toBeNull();
  });

  it("formats follow-up facts per request", () => {
    const chart = followUpView(flowOf(ID.final1).followUp!);
    expect(chart.title).toBe("60일 차트");
    expect(chart.status).toBe("가져옴");
    expect(chart.rows.find((r) => r.label === "60일 수익률")!.value).toBe("+38.4%");
    expect(chart.rows.find((r) => r.label === "60일 고점 대비")!.value).toBe("-2.1%");

    const disclosure = followUpView({
      request: "DISCLOSURE_CHECK",
      status: "done",
      skipped: ["SECTOR_MOVE"],
      disclosure: { impact: "negative", probability: 0.77, category: "capital_raise", materiality: "high", withheld: false },
    });
    expect(disclosure.rows).toEqual([
      { label: "공시 판정", value: "악재 0.77", ai: true },
      { label: "공시 종류", value: "자금 조달" },
      { label: "중요도", value: "중요도 높음" },
    ]);
    expect(disclosure.skipped).toEqual(["같은 업종 움직임"]);

    const sector = followUpView({ request: "SECTOR_MOVE", status: "done", skipped: [], sector: { scope: "index", peers: 41, peerMeanExcess5dPct: 1.24, symbolExcess5dPct: null } });
    expect(sector.rows.map((r) => r.value)).toEqual(["+1.2%p", "—", "41개"]);

    expect(followUpView({ request: "SECTOR_MOVE", status: "unavailable", skipped: [], sector: null })).toEqual({ title: "같은 업종 움직임", status: "가져오지 못함", rows: [], skipped: [] });
  });

  it("groups draft-vs-final rows: all, challenged/unchallenged, by challenge code, by follow-up", () => {
    const c = sampleAgentAccuracy(now).deliberation;
    const groups = groupPairRows(c.rows);
    expect(groups.map((g) => g.title)).toEqual(["전체", "반박 있음 · 없음", "반박 코드별", "되묻기별"]);
    // 코드 목록 순서(REPEATED_EVENT, MOOD_AGAINST, CHART_EXTENDED, …)를 따른다.
    expect(groups[2]!.rows.map((r) => r.key)).toEqual(["MOOD_AGAINST", "CHART_EXTENDED", "THIN_EVIDENCE"]);
    expect(groups[3]!.rows.map(pairRowLabel)).toEqual(["공시 판정 되묻기", "60일 차트"]);
    expect(pairRowLabel(groups[0]!.rows[0]!)).toBe("완료된 협의 전체");
    expect(pairRowLabel(groups[1]!.rows[1]!)).toBe("반박 없음");
  });

  it("is empty only when no pair and no review has been scored", () => {
    const zero: DeliberationPairRow = { group: "all", key: "all", n: 0, draftHits: 0, finalHits: 0, draftHitRate: null, finalHitRate: null, finalBetter: 0, finalWorse: 0, finalBetterRate: null };
    const review = { challengedN: 0, challengeRight: 0, challengeRightRate: null, unchallengedN: 0, noChallengeRight: 0, noChallengeRightRate: null };
    expect(isDeliberationEmpty({ rows: [], review })).toBe(true);
    expect(isDeliberationEmpty({ rows: [zero], review })).toBe(true);
    expect(isDeliberationEmpty({ rows: [{ ...zero, n: 1 }], review })).toBe(false);
    expect(isDeliberationEmpty(sampleAgentAccuracy(now).deliberation)).toBe(false);
  });
});
