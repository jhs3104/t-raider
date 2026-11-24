import type {
  AgentFlow,
  AgentKind,
  AgentMessage,
  DeliberationFlow,
  DeliberationPairRow,
  DeliberationStep,
  FlowArticle,
  FlowCluster,
  FlowJudgment,
  FlowOrder,
  FollowUpFacts,
} from "../api/types";
import type { Tone } from "./format";

// 에이전트 화면(ADR-0021 14절)의 순수 도우미. 이름은 docs/glossary.md를 따른다.

export const AGENT_LABEL: Record<AgentKind, string> = {
  DISCLOSURE: "공시 판정",
  MARKET_MOOD: "시장 분위기",
  TRADE_OPINION: "매매 의견",
  OPINION_REVIEW: "검토 에이전트",
};

export const AGENT_ORDER: AgentKind[] = ["DISCLOSURE", "MARKET_MOOD", "TRADE_OPINION", "OPINION_REVIEW"];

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
  // 검토 에이전트의 주 값. 반박은 악재가 아니므로 색을 입히지 않는다.
  challenge: { text: "반박 있음", tone: "neutral" },
  none: { text: "반박 없음", tone: "neutral" },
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
  draft: "초안",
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

// ---- 협의 (ADR-0022) ----

export const STEP_LABEL: Record<DeliberationStep, string> = { DRAFT: "초안", REVIEW: "검토", FINAL: "최종" };

/** 반박 코드. 순서는 화면의 표 순서다. */
export const CHALLENGE_LABEL: Record<string, string> = {
  NONE: "반박 없음",
  REPEATED_EVENT: "같은 사건 반복",
  MOOD_AGAINST: "분위기가 반대",
  CHART_EXTENDED: "이동평균에서 멀어짐·저항선 가까움",
  CHART_BROKEN: "추세선 이탈",
  THIN_EVIDENCE: "근거 부족",
  HOLDING_RISK: "보유 손실 확대",
  CONFLICTING_EVENTS: "호재·악재 섞임",
};

/** 되묻기 요청 코드. */
export const REQUEST_LABEL: Record<string, string> = {
  DISCLOSURE_CHECK: "공시 판정 되묻기",
  LONGER_CHART: "60일 차트",
  SECTOR_MOVE: "같은 업종 움직임",
};

export const challengeLabel = (code: string): string => CHALLENGE_LABEL[code] ?? code;
export const requestLabel = (code: string): string => REQUEST_LABEL[code] ?? code;

const strings = (v: unknown): string[] => (Array.isArray(v) ? v.filter((x): x is string => typeof x === "string") : []);
const finite = (v: unknown): number | null => (typeof v === "number" && Number.isFinite(v) ? v : null);

/** 검토 메시지(review-v1)의 저장 형식. NONE은 반박 목록에서 뺀다. 형이 다르면 빈 값. */
export function reviewDetails(details: Record<string, unknown>): { challenges: string[]; requests: string[]; adjustment: number | null } {
  return {
    challenges: strings(details.challenges).filter((c) => c !== "NONE"),
    requests: strings(details.requests),
    adjustment: finite(details.probabilityAdjustment),
  };
}

/** 부호를 붙인 확률 차이("+0.10", "-0.07", "0.00"). 없으면 "—". */
export function formatSignedP(v: number | null | undefined): string {
  if (v == null || Number.isNaN(v)) return "—";
  const r = Number(v.toFixed(2));
  return `${r > 0 ? "+" : r < 0 ? "-" : ""}${Math.abs(r).toFixed(2)}`;
}

export interface ProbabilityPoint {
  key: "draft" | "suggested" | "final";
  label: string;
  p: number | null;
}

/**
 * 협의의 확률 흐름: 초안 → 검토가 제안한 확률 → 최종. 검토가 없으면 제안 칸을 빼고,
 * 최종이 없으면 그 칸의 p가 null이다. change는 최종 - 초안(둘 다 있을 때만).
 */
export function probabilityPath(d: DeliberationFlow): { points: ProbabilityPoint[]; change: number | null } {
  const step = (s: DeliberationStep) => d.steps.find((m) => m.step === s) ?? null;
  const draft = step("DRAFT");
  const review = step("REVIEW");
  const final = step("FINAL");
  const points: ProbabilityPoint[] = [{ key: "draft", label: "초안", p: draft?.probability ?? null }];
  // 검토 메시지의 확률이 서버가 저장한 제안 확률(초안 + 조정, [0, 1]로 자름)이다.
  if (review) points.push({ key: "suggested", label: "검토 제안", p: review.probability });
  points.push({ key: "final", label: "최종", p: final?.probability ?? null });
  const change = draft && final ? final.probability - draft.probability : null;
  return { points, change };
}

/** 이미 % 단위인 값을 부호 붙은 백분율("+12.3%")로. */
function formatPct(v: number | null | undefined): string {
  if (v == null || Number.isNaN(v)) return "—";
  const r = Number(v.toFixed(1));
  return `${r > 0 ? "+" : r < 0 ? "-" : ""}${Math.abs(r).toFixed(1)}%`;
}

const FOLLOW_UP_STATUS: Record<string, string> = { done: "가져옴", nothing_found: "찾은 것 없음", unavailable: "가져오지 못함" };

export interface FollowUpView {
  title: string;
  status: string;
  /** ai는 공시 판정처럼 다른 에이전트의 판단을 가져온 줄. 사실 칸 안에서도 따로 표시한다. */
  rows: { label: string; value: string; ai?: boolean }[];
  skipped: string[];
}

/** 되묻기 결과를 화면 줄로. 필드가 없으면 그 줄을 뺀다. */
export function followUpView(f: FollowUpFacts): FollowUpView {
  const rows: FollowUpView["rows"] = [];
  if (f.request === "DISCLOSURE_CHECK" && f.disclosure) {
    const d = f.disclosure;
    const p = finite(d.probability);
    const impact = d.impact ? messageLabel(d.impact).text : "—";
    rows.push({ label: "공시 판정", value: `${impact}${p != null ? ` ${p.toFixed(2)}` : ""}${d.withheld ? " · 판단 보류" : ""}`, ai: true });
    rows.push({ label: "공시 종류", value: DETAIL_LABEL.category?.[d.category] ?? d.category });
    rows.push({ label: "중요도", value: DETAIL_LABEL.materiality?.[d.materiality] ?? d.materiality });
  }
  if (f.request === "LONGER_CHART" && f.chart60) {
    const c = f.chart60;
    rows.push({ label: "60일 수익률", value: formatPct(c.return60dPct) });
    rows.push({ label: "60일 이동평균과 거리", value: formatPct(c.smaGapPct60) });
    rows.push({ label: "60일 고점 대비", value: formatPct(c.fromHigh60Pct) });
    rows.push({ label: "60일 저점 대비", value: formatPct(c.fromLow60Pct) });
    rows.push({ label: "기준 봉", value: `${c.asOfBar} · ${c.bars}봉` });
  }
  if (f.request === "SECTOR_MOVE" && f.sector) {
    const x = f.sector;
    rows.push({ label: x.scope === "sector" ? "같은 업종 5일 초과수익 평균" : "같은 지수 5일 초과수익 평균", value: `${formatPct(x.peerMeanExcess5dPct)}p` });
    rows.push({ label: "이 종목 5일 초과수익", value: x.symbolExcess5dPct == null ? "—" : `${formatPct(x.symbolExcess5dPct)}p` });
    rows.push({ label: "비교한 종목", value: `${x.peers}개` });
  }
  return { title: requestLabel(f.request), status: FOLLOW_UP_STATUS[f.status] ?? f.status, rows, skipped: f.skipped.map(requestLabel) };
}

type PairGroup = DeliberationPairRow["group"];

const PAIR_GROUP_TITLE: Record<PairGroup, string> = { all: "전체", review: "반박 있음 · 없음", challenge: "반박 코드별", followUp: "되묻기별" };
const PAIR_GROUPS: PairGroup[] = ["all", "review", "challenge", "followUp"];
const REVIEW_KEY_LABEL: Record<string, string> = { challenged: "반박 있음", unchallenged: "반박 없음" };

/** 초안 vs 최종 비교 줄 하나의 이름. */
export function pairRowLabel(r: DeliberationPairRow): string {
  switch (r.group) {
    case "all":
      return "완료된 협의 전체";
    case "review":
      return REVIEW_KEY_LABEL[r.key] ?? r.key;
    case "challenge":
      return challengeLabel(r.key);
    case "followUp":
      return requestLabel(r.key);
    default:
      return r.key;
  }
}

/** 비교 줄을 전체 → 반박 있음·없음 → 반박 코드별 → 되묻기별로 묶는다. 묶음 안은 코드 목록 순서, 빈 묶음은 뺀다. */
export function groupPairRows(rows: DeliberationPairRow[]): { group: PairGroup; title: string; rows: DeliberationPairRow[] }[] {
  const keyOrder: Record<PairGroup, string[]> = { all: [], review: Object.keys(REVIEW_KEY_LABEL), challenge: Object.keys(CHALLENGE_LABEL), followUp: Object.keys(REQUEST_LABEL) };
  const rank = (r: DeliberationPairRow) => {
    const i = keyOrder[r.group]?.indexOf(r.key) ?? -1;
    return i < 0 ? Number.MAX_SAFE_INTEGER : i;
  };
  return PAIR_GROUPS.map((g) => ({ group: g, title: PAIR_GROUP_TITLE[g], rows: rows.filter((r) => r.group === g).sort((a, b) => rank(a) - rank(b)) })).filter((g) => g.rows.length > 0);
}

/** 채점된 협의 짝이 하나도 없으면 true(빈 상태를 보인다). */
export const isDeliberationEmpty = (c: { rows: DeliberationPairRow[]; review: { challengedN: number; unchallengedN: number } }): boolean =>
  c.rows.every((r) => r.n === 0) && c.review.challengedN === 0 && c.review.unchallengedN === 0;

/** 흐름 한 단계. 사실(fact)과 AI 판단(ai)은 다른 모양으로 그린다. */
export type FlowStage =
  | { key: "articles"; title: string; kind: "fact"; articles: FlowArticle[]; clusters: FlowCluster[] }
  | { key: "indicators"; title: string; kind: "fact"; indicators: AgentFlow["indicators"] }
  | { key: "judgments"; title: string; kind: "ai"; judgments: FlowJudgment[]; messages: AgentMessage[] }
  | { key: "mood"; title: string; kind: "ai"; messages: AgentMessage[] }
  | { key: "opinion"; title: string; kind: "ai"; messages: AgentMessage[]; deliberation: DeliberationFlow | null }
  | { key: "orders"; title: string; kind: "fact"; orders: FlowOrder[]; expected: boolean };

/**
 * 흐름을 기사 → 지표 → 판정·공시 판정 → 분위기 → 의견 → 주문 순서로 편다. 고른 메시지는 자기 종류의 단계에 들어간다.
 * 빈 단계는 뺀다. 주문 단계는 의견이 하나라도 있으면 비어도 남겨 "이어진 주문 없음"을 보인다.
 */
export function flowStages(flow: AgentFlow): FlowStage[] {
  const seen = new Set<string>();
  const all = [...flow.upstream, flow.message, ...flow.downstream].filter((m) => {
    if (seen.has(m.id)) return false;
    seen.add(m.id);
    return true;
  });
  const byAgent = (agent: AgentKind) => all.filter((m) => m.agent === agent);
  const deliberation = flow.deliberation ?? null;
  // 협의의 단계와 비교용 한 번짜리 의견은 협의 줄 안에 그리므로 따로 늘어놓지 않는다.
  const inChain = new Set<string>(deliberation ? [...deliberation.steps.map((m) => m.id), ...(deliberation.oneShot ? [deliberation.oneShot.id] : [])] : []);
  const opinions = [...byAgent("TRADE_OPINION"), ...byAgent("OPINION_REVIEW")].filter((m) => !inChain.has(m.id));
  const hasOpinion = opinions.length > 0 || deliberation != null;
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
  if (hasOpinion) stages.push({ key: "opinion", title: deliberation ? "매매 의견 · 협의" : "매매 의견", kind: "ai", messages: opinions, deliberation });
  if (flow.orders.length > 0 || hasOpinion) {
    stages.push({ key: "orders", title: "모의 주문", kind: "fact", orders: flow.orders, expected: hasOpinion });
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

const BASIS_KEYS = ["news", "disclosure", "chart", "mood", "holding"];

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
  // opinion-v3부터 basis는 다섯 칸을 켜고 끄는 객체다.
  const basis = details.basis;
  if (basis && typeof basis === "object" && !Array.isArray(basis)) {
    for (const k of BASIS_KEYS) if ((basis as Record<string, unknown>)[k] === true) out.push(label("basis", k));
  }
  // 분위기는 LLM 출력이 details.llm 안에 있다.
  const llm = details.llm;
  if (llm && typeof llm === "object" && !Array.isArray(llm)) {
    const drivers = (llm as Record<string, unknown>).drivers;
    if (Array.isArray(drivers)) for (const x of drivers) if (typeof x === "string") out.push(label("drivers", x));
  }
  return out;
}
