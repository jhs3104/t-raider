import type { Verdict } from "../api/types";
import { formatProbability, verdictTone } from "../lib/format";

export interface VerdictLike {
  verdict: Verdict;
  label: string;
  probability: number;
  withheld: boolean;
}

/**
 * 판정 배지: "호재 0.86", "악재 0.78", "판단 보류 0.52", 판정이 없으면 "판정 대기".
 * 색만으로 구분하지 않도록 글자(호재/악재)를 늘 함께 쓴다.
 */
export function VerdictBadge({ judgment }: { judgment: VerdictLike | null }) {
  if (!judgment) {
    return <span className="verdict verdict--pending">판정 대기</span>;
  }
  const tone = verdictTone(judgment.verdict, judgment.withheld);
  const cls = judgment.withheld ? "verdict--withheld" : `verdict--${tone}`;
  const p = formatProbability(judgment.probability);
  return (
    <span className={`verdict ${cls}`} aria-label={`${judgment.label}, 확률 ${p}`}>
      <span aria-hidden="true">{judgment.label}</span>
      <span className="verdict__p num" aria-hidden="true">
        {p}
      </span>
    </span>
  );
}
