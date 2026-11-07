import type { Tone } from "../lib/format";
import { sparklinePath } from "../lib/sparkline";

/** 그림 좌표. 화면에서는 카드 폭에 맞춰 가로로 늘어나고, 선 굵기는 늘어나지 않는다(non-scaling-stroke). */
const W = 200;
const H = 40;
/** 선이 위아래 끝에서 잘리지 않도록 둔 여백. */
const PAD = 3;

/**
 * 작은 추세선. 축과 눈금 없이 모양만 보이고, 색은 카드의 등락 방향(빨강 상승 · 파랑 하락 · 회색 보합)을 따른다.
 * `label`은 추세선이 덮는 구간이다. 화면 읽기 프로그램이 읽고, 마우스를 올리면 풍선 도움말로 보인다.
 */
export function Sparkline({ values, tone, label }: { values: number[]; tone: Tone; label: string }) {
  const d = sparklinePath(values, W, H - PAD * 2);
  if (!d) return <p className="sparkline sparkline--empty">추세선 없음</p>;
  return (
    <svg className={`sparkline sparkline--${tone}`} viewBox={`0 ${-PAD} ${W} ${H}`} preserveAspectRatio="none" role="img" aria-label={`추세선 ${label}`}>
      <title>{`추세선 ${label}`}</title>
      <path d={d} />
    </svg>
  );
}
