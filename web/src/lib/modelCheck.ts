import type { MarketCode } from "../api/types";
import type { LabelValue, ModelCheckStatus, ModelScore } from "../api/types.modelcheck";

export const LABEL_TEXT: Record<LabelValue, string> = { POSITIVE: "호재", NEGATIVE: "악재", NEUTRAL: "중립" };

export type ShortcutAction = { type: "label"; value: LabelValue } | { type: "skip" } | { type: "undo" };

/** 1 호재 / 2 악재 / 3 중립 / Space 건너뛰기 / U 되돌리기. 다른 키는 null. 수정 키를 누른 채면 무시한다. */
export function shortcutFor(e: { key: string; ctrlKey?: boolean; metaKey?: boolean; altKey?: boolean }): ShortcutAction | null {
  if (e.ctrlKey || e.metaKey || e.altKey) return null;
  switch (e.key) {
    case "1":
      return { type: "label", value: "POSITIVE" };
    case "2":
      return { type: "label", value: "NEGATIVE" };
    case "3":
      return { type: "label", value: "NEUTRAL" };
    case " ":
    case "Spacebar":
      return { type: "skip" };
    case "u":
    case "U":
      return { type: "undo" };
    default:
      return null;
  }
}

/** 글자를 입력하는 칸에서는 단축키를 쓰지 않는다. */
export function isTypingTarget(el: EventTarget | null): boolean {
  if (!(el instanceof HTMLElement)) return false;
  return el.isContentEditable || ["INPUT", "TEXTAREA", "SELECT"].includes(el.tagName);
}

/** "국내 37/100 · 미국 12/100" */
export function progressText(s: Pick<ModelCheckStatus, "labeledKr" | "labeledUs" | "targetPerMarket">): string {
  return `국내 ${s.labeledKr}/${s.targetPerMarket} · 미국 ${s.labeledUs}/${s.targetPerMarket}`;
}

/** 시장별 진행 비율(0~1, 목표를 넘으면 1). */
export function progressRatio(done: number, target: number): number {
  return target <= 0 ? 1 : Math.min(1, Math.max(0, done / target));
}

/** 정답을 붙이거나 지운 직후 진행 수를 미리 바꾼다(서버 응답 전에 숫자가 움직이게). */
export function bumpStatus(s: ModelCheckStatus, market: MarketCode, delta: 1 | -1): ModelCheckStatus {
  const kr = Math.max(0, s.labeledKr + (market === "KR" ? delta : 0));
  const us = Math.max(0, s.labeledUs + (market === "US" ? delta : 0));
  return { ...s, labeledKr: kr, labeledUs: us, done: kr >= s.targetPerMarket && us >= s.targetPerMarket };
}

/** 같은 (기사, 대상)인지 비교하는 키. */
export function pairKey(articleId: string, symbol: string | null, market: MarketCode): string {
  return `${articleId}|${symbol ?? ""}|${market}`;
}

/** 모델 한 줄의 표시 이름: "jev · v1". 프롬프트 버전이 없으면 모델 ID만. */
export function modelLabel(m: Pick<ModelScore, "modelId" | "promptVersion">): string {
  return m.promptVersion ? `${m.modelId} · ${m.promptVersion}` : m.modelId;
}

/** 칸 배경 농도(0~0.6): 그 행(정답) 합계 대비 비율. 행 합계가 0이면 0. */
export function cellIntensity(count: number, rowTotal: number): number {
  return rowTotal <= 0 ? 0 : Math.round((count / rowTotal) * 0.6 * 100) / 100;
}
