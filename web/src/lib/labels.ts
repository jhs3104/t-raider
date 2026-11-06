import type { Impact, Judgment, NewsItem, SourceType } from "../api/types";

export const SOURCE_TYPE_LABEL: Record<SourceType, string> = {
  NAVER_NEWS: "네이버 뉴스",
  DART: "DART 공시",
  EDGAR: "SEC 공시",
};

export const IMPACT_LABEL: Record<Impact, string> = {
  POSITIVE: "호재",
  NEGATIVE: "악재",
  NEUTRAL: "중립",
};

/** 국내 종목 코드는 6자리 숫자다. 그 밖은 미국 종목으로 본다. */
export function marketOf(symbol: string): "KR" | "US" {
  return /^\d{6}$/.test(symbol) ? "KR" : "US";
}

/**
 * 한 줄 근거를 쓴 모델. API는 근거를 주 판정자 판정에 붙여 주지만, 실제로는 로컬 LLM이 쓴 근거일 수 있다.
 * 같은 근거를 가진 다른 판정이 있으면 그 모델 이름을 쓴다(근거와 판정을 쓴 모델을 섞어 보이지 않으려고).
 */
export function reasonAuthor(item: Pick<NewsItem, "judgment" | "otherJudgments">): string | null {
  const j = item.judgment;
  if (!j?.reason) return null;
  const same = item.otherJudgments.filter((o) => o.reason === j.reason);
  const preferred = same.find((o) => o.modelId.startsWith("ollama:") || o.modelId === "fake-llm") ?? same[0];
  return preferred?.modelId ?? j.modelId;
}

/** "판단 보류 0.52"처럼 배지에 들어갈 글자. */
export function verdictText(j: Judgment | null): string {
  if (!j) return "판정 대기";
  return j.label;
}
