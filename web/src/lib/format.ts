import type { Verdict } from "../api/types";

/** 화면의 시각은 모두 한국 시간으로 적는다. 실행 기계의 시간대 설정과 상관없다. */
const ZONE = "Asia/Seoul";
const DASH = "—";

const numberFormats = new Map<number, Intl.NumberFormat>();
function numberFormat(digits: number): Intl.NumberFormat {
  let f = numberFormats.get(digits);
  if (!f) {
    f = new Intl.NumberFormat("en-US", { minimumFractionDigits: digits, maximumFractionDigits: digits });
    numberFormats.set(digits, f);
  }
  return f;
}

/** 화면에 적는 자리(digits)에서 반올림한 값. 글자의 부호와 색이 같은 반올림을 보게 하려고 한 곳에 둔다. */
export const roundTo = (value: number, digits: number): number => Number(value.toFixed(digits));

/** 좌표·이동평균처럼 소수 둘째 자리까지 반올림. */
export const round2 = (value: number): number => Math.round(value * 100) / 100;

/** 반올림한 결과가 0이면 부호를 떼어 "-0.00"이 나오지 않게 한다. */
function signed(value: number, digits: number, suffix = ""): string {
  const rounded = roundTo(value, digits);
  const body = numberFormat(digits).format(Math.abs(rounded));
  if (rounded > 0) return `+${body}${suffix}`;
  if (rounded < 0) return `-${body}${suffix}`;
  return `${body}${suffix}`;
}

/** 종목 가격: 국내는 "74,200원", 미국은 "$182.34". */
export function formatPrice(value: number, market: "KR" | "US"): string {
  return market === "KR" ? `${formatNumber(value, 0)}원` : `$${formatNumber(value, 2)}`;
}

/** 달러 가격의 원화 환산 "≈ 254,120원". 환율이 없으면 null(달러만 보인다). */
export function formatKrwEquivalent(usd: number, usdKrw: number | null | undefined): string | null {
  if (usdKrw == null || !Number.isFinite(usdKrw) || usdKrw <= 0) return null;
  return `≈ ${formatNumber(usd * usdKrw, 0)}원`;
}

/** 비율(0.0084)을 부호 붙은 백분율("+0.84%")로. 값이 없으면 "—". */
export function formatChangeRate(rate: number | null | undefined, digits = 2): string {
  if (rate == null || Number.isNaN(rate)) return DASH;
  return signed(rate * 100, digits, "%");
}

/** 등락 폭(33.2)을 부호 붙은 숫자("+33.20")로. */
export function formatChange(change: number | null | undefined, digits = 2): string {
  if (change == null || Number.isNaN(change)) return DASH;
  return signed(change, digits);
}

/** 천 단위 쉼표와 고정 소수 자리. */
export function formatNumber(value: number | null | undefined, digits = 0): string {
  if (value == null || Number.isNaN(value)) return DASH;
  return numberFormat(digits).format(value);
}

/** 비율을 CSS 너비·위치(`style.width`)로: 0.625 → "62.5%". */
export const cssPercent = (ratio: number): string => `${ratio * 100}%`;

/** 적중률·호재 비율 같은 비율(0.625 → "62.5%"). */
export function formatRatio(ratio: number | null | undefined): string {
  if (ratio == null || Number.isNaN(ratio)) return DASH;
  return `${(ratio * 100).toFixed(1)}%`;
}

export type Tone = "up" | "down" | "neutral";

/** 호재=up(빨강), 악재=down(파랑), 중립·판단 보류·판정 없음=neutral. */
export function verdictTone(v: Verdict | null | undefined, withheld = false): Tone {
  if (withheld || v == null) return "neutral";
  if (v === "POSITIVE") return "up";
  if (v === "NEGATIVE") return "down";
  return "neutral";
}

/** 등락 숫자의 색. */
export function changeTone(value: number | null | undefined): Tone {
  if (value == null || value === 0 || Number.isNaN(value)) return "neutral";
  return value > 0 ? "up" : "down";
}

interface SeoulParts {
  month: number;
  day: number;
  hour: string;
  minute: string;
  weekday: string;
}

const partsFormat = new Intl.DateTimeFormat("ko-KR", {
  timeZone: ZONE,
  month: "numeric",
  day: "numeric",
  hour: "2-digit",
  minute: "2-digit",
  weekday: "short",
  hourCycle: "h23",
});

function seoulParts(date: Date): SeoulParts {
  const get = (type: Intl.DateTimeFormatPartTypes) => partsFormat.formatToParts(date).find((p) => p.type === type)?.value ?? "";
  return {
    month: Number(get("month")),
    day: Number(get("day")),
    hour: get("hour").padStart(2, "0"),
    minute: get("minute").padStart(2, "0"),
    weekday: get("weekday"),
  };
}

/** 한국 시간은 UTC+9 고정(서머타임 없음). */
export const KST_OFFSET_MS = 9 * 3600_000;

/** 한국 날짜 "2026-11-06". */
export const seoulDay = (d: Date): string => new Date(d.getTime() + KST_OFFSET_MS).toISOString().slice(0, 10);

function toDate(iso: string | Date): Date {
  return iso instanceof Date ? iso : new Date(iso);
}

/** "09:42" (한국 시간). */
export function formatClock(iso: string | Date): string {
  const p = seoulParts(toDate(iso));
  return `${p.hour}:${p.minute}`;
}

/** "11월 6일 09:42" (한국 시간). */
export function formatShortDateTime(iso: string | Date): string {
  const p = seoulParts(toDate(iso));
  return `${p.month}월 ${p.day}일 ${p.hour}:${p.minute}`;
}

/** "11월 6일 (금) 09:42" (한국 시간). 화면 제목 줄의 기준 시각. */
export function formatDateTime(iso: string | Date): string {
  const p = seoulParts(toDate(iso));
  return `${p.month}월 ${p.day}일 (${p.weekday}) ${p.hour}:${p.minute}`;
}

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;

/** "방금", "10분 전", "2시간 전", 하루가 넘으면 "11월 6일 09:42". */
export function formatRelativeTime(iso: string | Date, now: Date = new Date()): string {
  const elapsed = now.getTime() - toDate(iso).getTime();
  if (elapsed < MINUTE) return "방금";
  if (elapsed < HOUR) return `${Math.floor(elapsed / MINUTE)}분 전`;
  if (elapsed < DAY) return `${Math.floor(elapsed / HOUR)}시간 전`;
  return formatShortDateTime(iso);
}
