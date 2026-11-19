// 판정 모델 확인 관문 (ModelCheckController, ADR-0019)의 JSON 모양.
import type { MarketCode } from "./types";

/** 사람이 정한 정답. 모델의 판정(Verdict)과 같은 글자지만 다른 개념이라 따로 둔다. */
export type LabelValue = "POSITIVE" | "NEGATIVE" | "NEUTRAL";

export interface LabelTarget {
  /** 시장 전체 대상이면 null. */
  symbol: string | null;
  name: string;
  market: MarketCode;
}

/** 정답 대기열의 한 건. 모델의 판정·확률·근거는 일부러 없다. */
export interface LabelQueueItem {
  articleId: string;
  target: LabelTarget;
  title: string;
  summary: string;
  publisher: string | null;
  publishedAt: string;
  url: string;
}

export interface LabelEntry {
  articleId: string;
  target: LabelTarget;
  label: LabelValue;
  labeledAt: string;
  note: string | null;
  revision: number;
  title: string | null;
  url: string | null;
}

export interface LabelRequest {
  articleId: string;
  target: { symbol: string | null; market: MarketCode };
}

export interface ModelCheckStatus {
  labeledKr: number;
  labeledUs: number;
  targetPerMarket: number;
  done: boolean;
}

export interface ClassScore {
  label: LabelValue;
  precision: number | null;
  recall: number | null;
  support: number;
}

export interface CalibrationBucket {
  key: string;
  n: number;
  correct: number;
  accuracy: number | null;
}

export interface MarketScore {
  market: MarketCode;
  nLabeled: number;
  nJudged: number;
  nWithheld: number;
  nScored: number;
  accuracy: number | null;
}

export interface ModelScore {
  modelId: string;
  promptVersion: string;
  nLabeled: number;
  nJudged: number;
  nWithheld: number;
  withheldRate: number | null;
  nScored: number;
  correct: number;
  accuracy: number | null;
  /** confusion[정답][모델 답], 순서는 ModelCheckReport.labels. */
  confusion: number[][];
  classes: ClassScore[];
  calibration: CalibrationBucket[];
  byMarket: MarketScore[];
}

export interface ModelCheckReport {
  nLabeled: number;
  labels: LabelValue[];
  models: ModelScore[];
}
