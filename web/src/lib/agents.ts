import type { AgentFlow, AgentKind, AgentMessage, FlowArticle, FlowCluster, FlowJudgment, FlowOrder } from "../api/types";
import type { Tone } from "./format";

// 에이전트 화면(ADR-0021 14절)의 순수 도우미. 이름은 docs/glossary.md를 따른다.

export const AGENT_LABEL: Record<AgentKind, string> = {
  DISCLOSURE: "공시 판정",
  MARKET_MOOD: "시장 분위기",
  TRADE_OPINION: "매매 의견",
};

export const AGENT_ORDER: AgentKind[] = ["DISCLOSURE", "MARKET_MOOD", "TRADE_OPINION"];

/** 버린 출력 비율이 이 값을 넘으면 경고한다(ADR-0021 15절). */
export const REJECTED_WARN_RATE = 0.05;

export const isRejectedRateHigh = (rate: number | null | undefined): boolean => rate != null && rate > REJECTED_WARN_RATE;

const LABELS: Record<string, { text: string; tone: Tone }> = {
  positive: { text: "호재", tone: "up" },
  negative: { text: "악재", tone: "down" },
  neutral: { text: "중립", tone: "neutral" },
  risk_on: { text: "위험 선호", tone: "up" },
  risk_off: { text: "위험 회피", tone: "down" },
  unknown: { text: "알 수 없음", tone: "neutral" },
  buy: { text: "매수 의견", tone: "up" },
  sell: { text: "매도 의견", tone: "down" },
  hold: { text: "보유 의견", tone: "neutral" },
};

/** 저장한 주 값(positive, risk_off, buy …)을 화면 말과 색으로. 모르는 값은 그대로 회색. */
export function messageLabel(label: string): { text: string; tone: Tone } {
  return LABELS[label.toLowerCase()] ?? { text: label, tone: "neutral" };
}

/** 같은 사건 비교표의 판정 칸 이름. */
export const JUDGMENT_CELL_LABEL: Record<string, string> = {
  positive: "호재",
  negative: "악재",
  neutral: "중립",
  withheld: "판단 보류",
  none: "판정 없음",
};

export const VARIANT_LABEL: Record<string, string> = {
  main: "주 값",
  combined: "합친 상태",
  numeric: "분위기 점수만",
  llm: "LLM만",
};

const REJECTION_LABEL: Record<string, string> = {
  unreachable: "응답 없음",
  timeout: "시간 초과",
  not_json: "JSON 아님",
  schema_invalid: "스키마 불일치",
  enum_unknown: "모르는 값",
  out_of_range: "범위 밖",
  too_long: "너무 김",
  save_failed: "저장 실패",
};

const NOT_ELIGIBLE_LABEL: Record<string, string> = {
  backfill: "소급 기사",
  no_primary_judgment: "주 판정자 판정 없음",
  judgment_withheld: "판정 판단 보류",
  judgment_late: "늦은 판정",
  judgment_neutral: "중립 판정",
  no_disclosure_assessment: "공시 판정 없음",
  disclosure_withheld: "공시 판정 판단 보류",
  low_materiality: "중요도 낮은 공시",
  not_a_tradable_symbol: "매매 대상 아님",
};

/** 의견을 부르지 않은 묶음의 사유(OpinionTriggerPolicy)를 화면 말로. */
export const notEligibleLabel = (reason: string): string => NOT_ELIGIBLE_LABEL[reason] ?? reason;

export const rejectionReasonLabel = (reason: string): string => REJECTION_LABEL[reason] ?? reason;

/** 지연(ms)을 "1.8초", "420ms"로. 없으면 "—". */
export function formatLatency(ms: number | null | undefined): string {
  if (ms == null || Number.isNaN(ms)) return "—";
  if (ms < 1000) return `${Math.round(ms)}ms`;
  return `${(ms / 1000).toFixed(1)}초`;
}

/** 비율 수익(0.0123)을 부호 붙은 백분율 포인트("+1.23%p"). 없으면 "—". */
export function formatExcess(v: number | null | undefined): string {
  if (v == null || Number.isNaN(v)) return "—";
  const r = Number((v * 100).toFixed(2));
  const body = Math.abs(r).toFixed(2);
  return `${r > 0 ? "+" : r < 0 ? "-" : ""}${body}%p`;
}

/** 적중 수 / 평가 수 "3/5". 평가가 없으면 "—". */
export const formatHits = (hits: number, scored: number): string => (scored === 0 ? "—" : `${hits}/${scored}`);

/** 흐름 한 단계. 사실(fact)과 AI 판단(ai)은 다른 모양으로 그린다. */
export type FlowStage =
  | { key: "articles"; title: string; kind: "fact"; articles: FlowArticle[]; clusters: FlowCluster[] }
  | { key: "indicators"; title: string; kind: "fact"; indicators: AgentFlow["indicators"] }
  | { key: "judgments"; title: string; kind: "ai"; judgments: FlowJudgment[]; messages: AgentMessage[] }
  | { key: "mood"; title: string; kind: "ai"; messages: AgentMessage[] }
  | { key: "opinion"; title: string; kind: "ai"; messages: AgentMessage[] }
  | { key: "orders"; title: string; kind: "fact"; orders: FlowOrder[]; expected: boolean };

/**
 * 흐름을 기사 → 지표 → 판정·공시 판정 → 분위기 → 의견 → 주문 순서로 편다. 고른 메시지는 자기 종류의 단계에 들어간다.
 * 빈 단계는 뺀다. 주문 단계는 의견이 하나라도 있으면 비어도 남겨 "이어진 주문 없음"을 보인다.
 */
export function flowStages(flow: AgentFlow): FlowStage[] {
  const all = [...flow.upstream, flow.message, ...flow.downstream];
  const byAgent = (agent: AgentKind) => all.filter((m) => m.agent === agent);
  const opinions = byAgent("TRADE_OPINION");
  const stages: FlowStage[] = [];
  if (flow.articles.length > 0 || flow.clusters.length > 0) {
    stages.push({ key: "articles", title: "기사", kind: "fact", articles: flow.articles, clusters: flow.clusters });
  }
  if (flow.indicators.length > 0) stages.push({ key: "indicators", title: "지표 관측", kind: "fact", indicators: flow.indicators });
  const disclosures = byAgent("DISCLOSURE");
  if (flow.judgments.length > 0 || disclosures.length > 0) {
    stages.push({ key: "judgments", title: "판정 · 공시 판정", kind: "ai", judgments: flow.judgments, messages: disclosures });
  }
  const moods = byAgent("MARKET_MOOD");
  if (moods.length > 0) stages.push({ key: "mood", title: "시장 분위기", kind: "ai", messages: moods });
  if (opinions.length > 0) stages.push({ key: "opinion", title: "매매 의견", kind: "ai", messages: opinions });
  if (flow.orders.length > 0 || opinions.length > 0) {
    stages.push({ key: "orders", title: "모의 주문", kind: "fact", orders: flow.orders, expected: opinions.length > 0 });
  }
  return stages;
}

/** 분위기 메시지의 저장 형식에서 화면에 적을 숫자. 없거나 형이 다르면 null. */
export function moodNumbers(details: Record<string, unknown>): { numericScore: number | null; numericState: string | null; llmState: string | null; combinedScore: number | null } {
  const num = (v: unknown) => (typeof v === "number" && Number.isFinite(v) ? v : null);
  const str = (v: unknown) => (typeof v === "string" ? v : null);
  return {
    numericScore: num(details.numericScore),
    numericState: str(details.numericState),
    llmState: str(details.llmState),
    combinedScore: num(details.combinedScore),
  };
}

const DETAIL_LABEL: Record<string, Record<string, string>> = {
  category: {
    earnings: "실적",
    guidance: "실적 전망",
    capital_raise: "자금 조달",
    buyback_dividend: "자사주·배당",
    m_and_a: "인수합병",
    contract: "계약",
    litigation_regulatory: "소송·규제",
    management_change: "경영진 변경",
    ownership_change: "지분 변동",
    routine: "정기 공시",
    other: "기타",
  },
  materiality: { high: "중요도 높음", medium: "중요도 보통", low: "중요도 낮음" },
  basis: { news: "근거: 뉴스", disclosure: "근거: 공시", chart: "근거: 차트", mood: "근거: 분위기", holding: "근거: 보유" },
  drivers: { rates: "금리", fx: "환율", conflict: "분쟁", trade: "무역", oil: "유가", policy: "정책", earnings: "실적", other: "기타" },
};

/** 고정 출력의 enum 값(공시 종류·중요도, 의견의 basis, 분위기의 drivers)을 화면 말로. 모르는 값은 그대로 둔다. */
export function detailTags(details: Record<string, unknown>): string[] {
  const out: string[] = [];
  const label = (key: string, v: string) => DETAIL_LABEL[key]?.[v] ?? v;
  for (const key of ["category", "materiality"]) {
    const v = details[key];
    if (typeof v === "string") out.push(label(key, v));
  }
  for (const key of ["basis", "drivers"]) {
    const v = details[key];
    if (Array.isArray(v)) for (const x of v) if (typeof x === "string") out.push(label(key, x));
  }
  // 분위기는 LLM 출력이 details.llm 안에 있다.
  const llm = details.llm;
  if (llm && typeof llm === "object" && !Array.isArray(llm)) {
    const drivers = (llm as Record<string, unknown>).drivers;
    if (Array.isArray(drivers)) for (const x of drivers) if (typeof x === "string") out.push(label("drivers", x));
  }
  return out;
}
