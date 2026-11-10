import type { Impact, NewsItem, SourceType } from "../api/types";

export const SOURCE_TYPE_LABEL: Record<SourceType, string> = {
  NAVER_NEWS: "네이버 뉴스",
  KIS_NEWS_KR: "한투 뉴스",
  KIS_NEWS_US: "한투 뉴스",
  YONHAP_RSS: "연합뉴스",
  DART: "DART 공시",
  EDGAR: "SEC 공시",
};

export const IMPACT_LABEL: Record<Impact, string> = {
  POSITIVE: "호재",
  NEGATIVE: "악재",
  NEUTRAL: "중립",
};

/** 판정이 기준값에 못 미쳐 매매에 쓰지 않는 상태의 이름. 차트 표시에는 짧은 이름을 쓴다. */
export const WITHHELD_LABEL = "판단 보류";
export const WITHHELD_SHORT = "보류";

/** 호재/악재/판단 보류로 뉴스를 거르는 선택지. */
export const VERDICT_FILTER_OPTIONS: { value: "all" | "POSITIVE" | "NEGATIVE" | "WITHHELD"; label: string }[] = [
  { value: "all", label: "전체" },
  { value: "POSITIVE", label: IMPACT_LABEL.POSITIVE },
  { value: "NEGATIVE", label: IMPACT_LABEL.NEGATIVE },
  { value: "WITHHELD", label: WITHHELD_LABEL },
];

/** 국내 종목 코드는 6자리 숫자다. */
export const isKrCode = (symbol: string): boolean => /^\d{6}$/.test(symbol);

/** 국내 종목 코드가 아니면 미국 종목으로 본다. */
export function marketOf(symbol: string): "KR" | "US" {
  return isKrCode(symbol) ? "KR" : "US";
}

const EXCHANGE_LABEL: Record<string, string> = {
  KOSPI: "코스피",
  KOSDAQ: "코스닥",
  NASDAQ: "나스닥",
  NYSE: "NYSE",
  AMEX: "AMEX",
};

/** 거래소 표시 이름. 모르는 거래소(null 포함)는 시장 이름(국내/미국)으로 대신한다. */
export function exchangeLabel(exchange: string | null | undefined, market: "KR" | "US"): string {
  return (exchange ? EXCHANGE_LABEL[exchange] : undefined) ?? (market === "KR" ? "국내" : "미국");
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
