import type { Granularity, SeriesPoint } from "../api/types";
import { formatChange, formatChangeRate, formatClock, formatNumber, formatShortDateTime, type Tone } from "./format";

// 글로벌 지표 카드의 계산: 추세선 경로와 값·등락·각주·시각 문구. React와 상관없는 순수 함수로 두어 테스트한다.

const DASH = "—";

/** 좌표는 소수 둘째 자리까지. -0은 0으로. */
function coord(n: number): string {
  const r = Math.round(n * 100) / 100;
  return String(r === 0 ? 0 : r);
}

/**
 * 추세선 SVG 경로. 가로는 점을 고르게 펴고, 세로는 가장 높은 값이 0, 가장 낮은 값이 `height`다.
 * 점이 없으면 "", 점이 하나이거나 값이 모두 같으면 가운데 수평선(높낮이를 지어내지 않는다).
 */
export function sparklinePath(points: number[], width: number, height: number): string {
  if (points.length === 0) return "";
  let min = points[0]!;
  let max = points[0]!;
  for (const v of points) {
    if (v < min) min = v;
    if (v > max) max = v;
  }
  if (points.length === 1 || max === min) {
    const mid = coord(height / 2);
    return `M0,${mid} L${coord(width)},${mid}`;
  }
  const stepX = width / (points.length - 1);
  return points.map((v, i) => `${i === 0 ? "M" : "L"}${coord(i * stepX)},${coord(((max - v) / (max - min)) * height)}`).join(" ");
}

/** 금리는 3자리, 원/달러 환율(1만 원 미만)은 2자리, 코인 원화 값은 정수, 달러·지수는 2자리. */
function digitsOf(unit: string, magnitude: number): number {
  if (unit === "%") return 3;
  if (unit === "원") return Math.abs(magnitude) < 10_000 ? 2 : 0;
  return 2;
}

const known = (n: number | null | undefined): n is number => n != null && Number.isFinite(n);

/** "4.868%", "1,384.90원", "133,450,000원", "$518.40", "3,981.60". 값이 없으면 "—". */
export function formatIndicatorValue(value: number | null, unit: string): string {
  if (!known(value)) return DASH;
  const body = formatNumber(value, digitsOf(unit, value));
  if (unit === "%") return `${body}%`;
  if (unit === "원") return `${body}원`;
  if (unit === "$") return `$${body}`;
  return body;
}

/**
 * 금리는 %p 차이 하나("+0.025%p"), 그 밖에는 등락 폭과 등락률("+380.50 +4.22%").
 * 원화 값은 `value`와 같은 소수 자리로 적는다(값이 없으면 등락 폭의 크기로 정한다). 아는 것이 없으면 "—".
 */
export function formatIndicatorChange(change: number | null, changeRate: number | null, unit: string, value: number | null = null): string {
  if (unit === "%") return known(change) ? `${formatChange(change, 3)}%p` : DASH;
  const parts: string[] = [];
  if (known(change)) parts.push(formatChange(change, changeDigits(unit, change, value)));
  if (known(changeRate)) parts.push(formatChangeRate(changeRate));
  return parts.length > 0 ? parts.join(" ") : DASH;
}

/** 등락 폭의 소수 자리: 금리는 3자리, 원화는 값과 같은 자리(값이 없으면 등락 폭의 크기로). */
function changeDigits(unit: string, change: number, value: number | null): number {
  return digitsOf(unit, known(value) ? value : change);
}

/** 화면에 적는 자리에서 반올림한 값. format.ts의 부호 규칙과 같은 반올림이다. */
const shown = (n: number, digits: number) => Number(n.toFixed(digits));

/**
 * 등락 색. 반올림해서 화면에 적는 값으로 정해 글자의 부호와 색이 늘 같다
 * (0.00001 오른 값은 "0.00 0.00%"로 부호 없이 적히므로 보합 회색). 값이 없으면 보합.
 */
export function indicatorTone(change: number | null, changeRate: number | null, unit: string, value: number | null = null): Tone {
  const signs: number[] = [];
  if (known(change)) signs.push(Math.sign(shown(change, unit === "%" ? 3 : changeDigits(unit, change, value))));
  if (unit !== "%" && known(changeRate)) signs.push(Math.sign(shown(changeRate * 100, 2)));
  const sign = signs.find((x) => x !== 0) ?? 0;
  return sign > 0 ? "up" : sign < 0 ? "down" : "neutral";
}

const GRANULARITY_LABEL: Record<Granularity, string> = { INTRADAY: "장중", DAILY: "일별" };

const words = (s: string) => s.replace(/[()]/g, " ").split(/\s+/).filter((w) => w.length > 0);

/**
 * 카드 아래 작은 글씨: 출처 · 장중/일별 · 추세선 기간 · 대신 쓴 ETF 메모. 앞에서 이미 보인 낱말뿐인 조각은 뺀다
 * (출처 "FRED (일별)"와 메모 "FRED 일별"을 두 번 적지 않도록). 값이 없으면 `granularity`에 null을 넘겨 갱신 단위를 뺀다.
 * `span`은 `trendSpan`이 낸 기간("2시간", "42일")이다. 추세선마다 기간이 달라 모양만으로 비교하지 않도록 적는다.
 */
export function indicatorFootnote(source: string, granularity: Granularity | null, note: string | null, span: string | null = null): string {
  const kept: string[] = [];
  for (const part of [source, granularity ? GRANULARITY_LABEL[granularity] : null, span ? `추세 ${span}` : null, note]) {
    if (!part) continue;
    const shown = new Set(kept.flatMap(words));
    if (words(part).every((w) => shown.has(w))) continue;
    kept.push(part);
  }
  return kept.join(" · ");
}

const KST_OFFSET_MS = 9 * 3600_000;
const seoulDay = (d: Date) => new Date(d.getTime() + KST_OFFSET_MS).toISOString().slice(0, 10);

/** 지표 값의 시각. 한국 날짜로 오늘이면 "14:20", 아니면 "11월 6일 06:00". */
export function indicatorTime(asOf: string, now: Date): string {
  const at = new Date(asOf);
  return seoulDay(at) === seoulDay(now) ? formatClock(at) : formatShortDateTime(at);
}

/** 추세선이 덮는 구간: "06:34 ~ 14:24 · 점 3개". 점이 없으면 "". 화면 읽기 프로그램과 마우스 풍선 도움말에 쓴다. */
export function seriesSpan(series: SeriesPoint[], now: Date): string {
  const first = series[0];
  const last = series[series.length - 1];
  if (!first || !last) return "";
  return `${indicatorTime(first.time, now)} ~ ${indicatorTime(last.time, now)} · 점 ${series.length}개`;
}

const MINUTE_MS = 60_000;
const HOUR_MS = 60 * MINUTE_MS;
const DAY_MS = 24 * HOUR_MS;

/** 추세선이 덮는 기간: 1시간 미만은 "30분", 이틀 미만은 "8시간", 그 이상은 달력 날수 "41일". 점이 둘 미만이거나 길이가 0이면 null. */
export function trendSpan(series: SeriesPoint[]): string | null {
  const first = series[0];
  const last = series[series.length - 1];
  if (!first || !last || series.length < 2) return null;
  const ms = new Date(last.time).getTime() - new Date(first.time).getTime();
  if (!(ms > 0)) return null;
  // 반올림한 값으로 단위를 고른다(59분 40초는 "60분"이 아니라 "1시간").
  const minutes = Math.max(1, Math.round(ms / MINUTE_MS));
  if (minutes < 60) return `${minutes}분`;
  const hours = Math.round(ms / HOUR_MS);
  if (hours < 48) return `${hours}시간`;
  return `${Math.round(ms / DAY_MS)}일`;
}
