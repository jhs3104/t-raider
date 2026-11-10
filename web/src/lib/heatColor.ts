// 히트맵 색: 등락률을 발산 척도로 바꾼다. 0 근처는 회색, 올라가면 빨강, 내려가면 파랑. ±CAP에서 가장 진하다.

/** 이 비율(3%) 이상은 같은 진하기. */
export const HEAT_CAP = 0.03;

type Rgb = [number, number, number];

const NEUTRAL: Rgb = [0x2d, 0x2f, 0x34];
const UP: Rgb = [0xf2, 0x60, 0x6b]; // --up
const DOWN: Rgb = [0x5b, 0x8d, 0xff]; // --down
/** 시세를 받지 못한 칸. 중립 회색보다 한 단계 어둡고 색이 없다. */
export const NO_DATA_COLOR = "#212227";

/** 등락률(0.012 = +1.2%) → 0..1 진하기. */
export function heatIntensity(rate: number | null | undefined): number {
  if (rate == null || Number.isNaN(rate)) return 0;
  return Math.min(Math.abs(rate) / HEAT_CAP, 1);
}

function mix(a: Rgb, b: Rgb, t: number): Rgb {
  return [0, 1, 2].map((i) => Math.round(a[i]! + (b[i]! - a[i]!) * t)) as Rgb;
}

const hex = (c: Rgb) => `#${c.map((v) => v.toString(16).padStart(2, "0")).join("")}`;

/** 배경색. 시세가 없으면 NO_DATA_COLOR. 진하기는 선형이 아니라 약간 눌러서(0.85 제곱) 작은 등락도 보이게 한다. */
export function heatColor(rate: number | null | undefined): string {
  if (rate == null || Number.isNaN(rate)) return NO_DATA_COLOR;
  const t = Math.pow(heatIntensity(rate), 0.85);
  return hex(mix(NEUTRAL, rate >= 0 ? UP : DOWN, t));
}

function luminance([r, g, b]: Rgb): number {
  const f = (v: number) => {
    const s = v / 255;
    return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
  };
  return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b);
}

/** 배경 위에 올릴 글자색: 어두운 배경이면 밝은 글자, 진한 빨강·파랑 위에서도 4.5:1 이상이 되도록 고른다. */
export function heatTextColor(rate: number | null | undefined): string {
  if (rate == null || Number.isNaN(rate)) return "#8f9197";
  const t = Math.pow(heatIntensity(rate), 0.85);
  const bg = mix(NEUTRAL, rate >= 0 ? UP : DOWN, t);
  const l = luminance(bg);
  const contrastWhite = 1.05 / (l + 0.05);
  const contrastDark = (l + 0.05) / (luminance([0x0f, 0x10, 0x12]) + 0.05);
  return contrastWhite >= contrastDark ? "#ffffff" : "#0f1012";
}
