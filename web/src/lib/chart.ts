import type { Candle, CandleInterval, CandleJudgment, MarketCode } from "../api/types";
import { KST_OFFSET_MS, round2 } from "./format";
import { IMPACT_LABEL, WITHHELD_LABEL } from "./labels";

/** Lightweight Charts에 넘기는 시각: 일봉은 "YYYY-MM-DD", 분봉은 한국 시간으로 옮긴 초. */
type ChartTime = string | number;

const KST_OFFSET_S = KST_OFFSET_MS / 1000;

const HAS_ZONE = /(Z|[+-]\d{2}:?\d{2})$/i;

/**
 * 서버는 봉 시각을 항상 UTC("...Z") 문자열로 준다. 오프셋이 없는 문자열이 오면 브라우저는 그것을 그 컴퓨터의 현지 시각으로
 * 읽어 시각이 어긋나므로, 서버 약속대로 UTC로 읽는다.
 */
export function parseInstant(iso: string): Date {
  return new Date(HAS_ZONE.test(iso) ? iso : `${iso}Z`);
}

const NY_DAY = new Intl.DateTimeFormat("en-CA", { timeZone: "America/New_York", year: "numeric", month: "2-digit", day: "2-digit" });
const NY_CLOCK = new Intl.DateTimeFormat("en-GB", { timeZone: "America/New_York", hour: "2-digit", minute: "2-digit", hourCycle: "h23" });

/**
 * 차트에 넘기는 시각.
 * - 분봉: 차트가 시각을 UTC로 그리므로 9시간을 더해 한국 시계 그대로 보이게 한다(국내·미국 모두 한국 시간).
 * - 국내 일봉: 한국 날짜.
 * - 미국 일봉: 미국 동부(뉴욕) 거래일 날짜. 한국 날짜로 찍으면 밤 거래 시간대 봉이 다음 날짜로 밀릴 수 있다.
 */
export function chartTime(iso: string, interval: CandleInterval, market: MarketCode = "KR"): ChartTime {
  const date = parseInstant(iso);
  if (interval === "1m") return Math.floor(date.getTime() / 1000) + KST_OFFSET_S;
  if (market === "US") return NY_DAY.format(date);
  return new Date(date.getTime() + KST_OFFSET_MS).toISOString().slice(0, 10);
}

/** 십자선 시간 표시. 분봉은 한국 시간, 미국 종목이면 뉴욕 시각을 괄호로 덧붙인다. 일봉(문자열)은 날짜 그대로. */
export function crosshairLabel(time: ChartTime, interval: CandleInterval, market: MarketCode): string {
  if (typeof time === "string") return time;
  const real = new Date((time - KST_OFFSET_S) * 1000); // chartTime이 더한 9시간을 되돌린 실제 시각
  const kst = new Date(time * 1000).toISOString();
  const base = `${kst.slice(5, 10).replace("-", "/")} ${kst.slice(11, 16)}`;
  return market === "US" && interval === "1m" ? `${base} 한국 (뉴욕 ${NY_CLOCK.format(real)})` : base;
}

/** 차트 아래에 적는 시간대·통화 안내. */
export function chartCaption(market: MarketCode, interval: CandleInterval): string {
  if (market === "KR") return interval === "1d" ? "시간: 한국 시간 날짜 · 가격: 원(KRW)" : "시간: 한국 시간(KST) · 가격: 원(KRW)";
  return interval === "1d" ? "시간: 미국 거래일 날짜(뉴욕 기준) · 가격: 달러(USD)" : "시간: 한국 시간(KST), 십자선에 뉴욕 시각 병기 · 가격: 달러(USD)";
}

/** 봉 합치기: 같은 시각은 뒤쪽 값으로 덮고, 오래된 봉부터 정렬한다. 더 이전 봉을 이어 붙이거나 최신 봉을 다시 읽을 때 쓴다. */
export function mergeCandles(...lists: Candle[][]): Candle[] {
  const byTime = new Map<number, Candle>();
  for (const list of lists) for (const c of list) byTime.set(parseInstant(c.time).getTime(), c);
  return [...byTime.entries()].sort((a, b) => a[0] - b[0]).map(([, c]) => c);
}

/** 합친 뒤 이전 첫 봉이 몇 번째로 밀렸는지(앞에 붙은 봉 개수). 못 찾으면 0. */
export function prependedCount(previousFirst: Candle | undefined, merged: Candle[]): number {
  if (!previousFirst) return 0;
  const t = parseInstant(previousFirst.time).getTime();
  return Math.max(0, merged.findIndex((c) => parseInstant(c.time).getTime() === t));
}

interface LinePoint {
  time: ChartTime;
  value: number;
}

/** 종가 단순 이동평균. 봉이 `period`개 모이기 전에는 점을 찍지 않는다. */
export function movingAverage(candles: Candle[], period: number, interval: CandleInterval, market: MarketCode = "KR"): LinePoint[] {
  const out: LinePoint[] = [];
  let sum = 0;
  candles.forEach((c, i) => {
    sum += c.close;
    if (i >= period) sum -= candles[i - period]!.close;
    if (i >= period - 1) out.push({ time: chartTime(c.time, interval, market), value: round2(sum / period) });
  });
  return out;
}

interface Palette {
  up: string;
  down: string;
}

interface Marker {
  time: ChartTime;
  position: "aboveBar" | "belowBar";
  shape: "arrowUp" | "arrowDown";
  color: string;
  text: string;
  /** 1이 기본 크기. 그 봉의 그 방향 기사가 MANY_ARTICLES건 이상이면 2. */
  size: number;
}

/** 이 건수부터 화살표를 크게 그린다. 호재 1건인 봉과 10건인 봉이 같은 무게로 보이지 않게 한다. */
export const MANY_ARTICLES = 5;

/** 봉 하나에 모인 판정 요약. 건수는 기사 수다. */
export interface BarJudgmentSummary {
  positive: number;
  negative: number;
  neutral: number;
  withheld: number;
  /** 호재·악재 기사 제목, 확률 높은 순으로 최대 HEADLINE_LIMIT건. 판단 보류와 중립은 넣지 않는다. */
  headlines: { verdict: "POSITIVE" | "NEGATIVE"; title: string; probability: number }[];
  /** headlines에 못 넣은 호재·악재 기사 수("외 N건"). */
  more: number;
}

const HEADLINE_LIMIT = 3;

/** 기사마다 판정 하나만 남긴다. 같은 기사를 다시 판정했으면 가장 늦게 한 판정을 쓴다. */
function latestPerArticle(judgments: CandleJudgment[]): CandleJudgment[] {
  const byArticle = new Map<string, CandleJudgment>();
  for (const j of judgments) {
    const prev = byArticle.get(j.articleId);
    if (!prev || parseInstant(j.judgedAt).getTime() >= parseInstant(prev.judgedAt).getTime()) byArticle.set(j.articleId, j);
  }
  return [...byArticle.values()];
}

/** 발행 시각이 속한 봉(발행 시각 이전에 시작한 마지막 봉)별로 판정을 묶는다. 첫 봉보다 먼저 나온 기사는 차트 범위 밖이라 뺀다. */
function judgmentsByBar(candles: Candle[], judgments: CandleJudgment[]): Map<number, CandleJudgment[]> {
  const starts = candles.map((c) => parseInstant(c.time).getTime());
  const byBar = new Map<number, CandleJudgment[]>();
  for (const j of latestPerArticle(judgments)) {
    const published = parseInstant(j.publishedAt).getTime();
    let lo = 0;
    let hi = starts.length; // starts[lo - 1] <= published < starts[hi]
    while (lo < hi) {
      const mid = (lo + hi) >> 1;
      if (starts[mid]! <= published) lo = mid + 1;
      else hi = mid;
    }
    const idx = lo - 1;
    if (idx < 0) continue;
    const list = byBar.get(idx);
    if (list) list.push(j);
    else byBar.set(idx, [j]);
  }
  return new Map([...byBar.entries()].sort((a, b) => a[0] - b[0]));
}

/**
 * 봉마다 판정 요약을 만든다(봉 위에 마우스를 올렸을 때 보여 준다). 열쇠는 chartTime이 주는 그 봉의 시각이다.
 * 판정이 없는 봉은 들어 있지 않다. 한 모델의 판정만 넘긴다: 여러 모델을 섞어 넘기면 기사마다 하나만 남아 건수가 뜻을 잃는다.
 */
export function barJudgmentSummaries(
  candles: Candle[],
  judgments: CandleJudgment[],
  interval: CandleInterval,
  market: MarketCode = "KR",
): Map<ChartTime, BarJudgmentSummary> {
  const out = new Map<ChartTime, BarJudgmentSummary>();
  for (const [idx, list] of judgmentsByBar(candles, judgments)) {
    const decided = list.filter((j) => !j.withheld);
    const directional = decided
      .filter((j): j is CandleJudgment & { verdict: "POSITIVE" | "NEGATIVE" } => j.verdict !== "NEUTRAL")
      .sort((a, b) => b.probability - a.probability);
    out.set(chartTime(candles[idx]!.time, interval, market), {
      positive: decided.filter((j) => j.verdict === "POSITIVE").length,
      negative: decided.filter((j) => j.verdict === "NEGATIVE").length,
      neutral: decided.filter((j) => j.verdict === "NEUTRAL").length,
      withheld: list.length - decided.length,
      headlines: directional.slice(0, HEADLINE_LIMIT).map((j) => ({ verdict: j.verdict, title: j.title, probability: j.probability })),
      more: Math.max(0, directional.length - HEADLINE_LIMIT),
    });
  }
  return out;
}

/** 봉 요약의 건수 조각. 0건인 항목은 뺀다. tone은 호재·악재에만 있다(화면이 빨강·파랑을 입힌다). */
export function judgmentCountParts(
  s: Pick<BarJudgmentSummary, "positive" | "negative" | "neutral" | "withheld">,
): { label: string; count: number; tone?: "up" | "down" }[] {
  const parts: { label: string; count: number; tone?: "up" | "down" }[] = [
    { label: IMPACT_LABEL.POSITIVE, count: s.positive, tone: "up" },
    { label: IMPACT_LABEL.NEGATIVE, count: s.negative, tone: "down" },
    { label: IMPACT_LABEL.NEUTRAL, count: s.neutral },
    { label: WITHHELD_LABEL, count: s.withheld },
  ];
  return parts.filter((p) => p.count > 0);
}

/** 봉 요약의 건수 한 줄: "호재 2 · 악재 1 · 판단 보류 1". 0건인 항목은 적지 않는다. */
export function judgmentCountsText(s: Pick<BarJudgmentSummary, "positive" | "negative" | "neutral" | "withheld">): string {
  return judgmentCountParts(s)
    .map((p) => `${p.label} ${p.count}`)
    .join(" · ");
}

/**
 * 판정을 차트 표시로 바꾼다. 봉 하나에 방향별로 표시 하나: 호재는 봉 아래 ▲, 악재는 봉 위 ▼.
 * 그 방향 기사가 MANY_ARTICLES건 이상이면 화살표를 크게 그린다. 글자는 붙이지 않는다: 일봉 120개면 봉 사이가 좁아 이웃 봉의 글자가 겹친다. 건수와 제목은 봉 요약에서 본다. 중립과 판단 보류는 표시하지 않는다.
 * 한 모델의 판정만 넘긴다.
 */
export function judgmentMarkers(
  candles: Candle[],
  judgments: CandleJudgment[],
  interval: CandleInterval,
  palette: Palette,
  market: MarketCode = "KR",
): Marker[] {
  const markers: Marker[] = [];
  for (const [time, s] of barJudgmentSummaries(candles, judgments, interval, market)) {
    if (s.positive > 0) markers.push({ time, position: "belowBar", shape: "arrowUp", color: palette.up, text: "", size: s.positive >= MANY_ARTICLES ? 2 : 1 });
    if (s.negative > 0) markers.push({ time, position: "aboveBar", shape: "arrowDown", color: palette.down, text: "", size: s.negative >= MANY_ARTICLES ? 2 : 1 });
  }
  return markers;
}

/**
 * 차트 표시에 쓸 판정 모델. 차트는 한 번에 한 모델의 판정만 보여 준다.
 * 모델을 골랐으면 그 모델, "전체"(all)면 주 판정자, 서버가 주 판정자를 알려 주지 않으면 목록의 첫 모델.
 */
export function chartJudgmentModel(models: string[], selected: string, primaryModelId: string | null | undefined): string | null {
  if (selected !== "all") return selected;
  return primaryModelId ?? models[0] ?? null;
}

/**
 * 판정 표시가 화면의 첫 봉보다 늦게 시작하면 그 시작 시각의 표시 글자(일봉은 날짜, 분봉은 한국 시간)를 준다.
 * 서버가 알려 주지 않았거나 첫 봉부터 다 들어 있으면 null. 앞쪽 봉에 표시가 없는 것이 판정이 없어서가 아님을 알리는 데 쓴다.
 */
export function judgmentsFromLabel(judgmentsFrom: string | null | undefined, candles: Candle[], interval: CandleInterval, market: MarketCode): string | null {
  const first = candles[0];
  if (!judgmentsFrom || !first) return null;
  if (parseInstant(judgmentsFrom).getTime() <= parseInstant(first.time).getTime()) return null;
  return crosshairLabel(chartTime(judgmentsFrom, interval, market), interval, market);
}

/**
 * 차트가 알려 준 시각을 실제 시각(ms)으로 되돌린다. 분봉은 chartTime이 더한 9시간을 빼고,
 * 일봉(날짜)은 같은 날짜의 봉이 있으면 그 봉의 시각을, 없으면 그 날짜 UTC 자정을 쓴다.
 */
export function chartTimeToMs(time: string | number, candles: Candle[], interval: CandleInterval, market: MarketCode): number {
  if (typeof time === "number") return (time - KST_OFFSET_S) * 1000;
  const bar = candles.find((c) => chartTime(c.time, interval, market) === time);
  return bar ? parseInstant(bar.time).getTime() : Date.parse(`${time}T00:00:00Z`);
}

/** 판정 기록 표의 한 줄: 기사 하나(또는 같은 날 제목과 판정이 같은 기사 묶음)와 모델별 판정. */
export interface JudgmentRow {
  key: string;
  title: string;
  /** 이 줄에 묶인 기사 수. 같은 날 제목이 같고 모델별 판정(호재/악재/중립/판단 보류)도 같은 기사를 한 줄로 접는다. */
  articles: number;
  /** 묶인 기사 가운데 가장 늦은 발행 시각과 가장 이른 발행 시각. 한 건이면 같다. */
  publishedAt: string;
  firstPublishedAt: string;
  /** 모델 ID -> 그 모델의 판정(묶음이면 가장 늦게 발행된 기사의 것). */
  byModel: Record<string, CandleJudgment>;
}

/**
 * 판정 목록을 표의 줄로 바꾼다. 판정 하나가 한 줄이면 같은 기사가 모델 수만큼 되풀이되므로 기사 하나를 한 줄로 두고 모델을 열로 편다.
 * 같은 공시가 하루에 여러 번 올라오는 경우처럼 같은 날 제목과 모델별 판정이 같은 기사는 한 줄로 접고 건수를 적는다. 최신 발행 먼저.
 */
export function judgmentRows(judgments: CandleJudgment[]): JudgmentRow[] {
  const byArticle = new Map<string, JudgmentRow>();
  for (const j of judgments) {
    let row = byArticle.get(j.articleId);
    if (!row) {
      row = { key: j.articleId, title: j.title, articles: 1, publishedAt: j.publishedAt, firstPublishedAt: j.publishedAt, byModel: {} };
      byArticle.set(j.articleId, row);
    }
    const prev = row.byModel[j.modelId];
    if (!prev || parseInstant(j.judgedAt).getTime() >= parseInstant(prev.judgedAt).getTime()) row.byModel[j.modelId] = j;
  }
  const at = (iso: string) => parseInstant(iso).getTime();
  const sorted = [...byArticle.values()].sort((a, b) => at(b.publishedAt) - at(a.publishedAt));
  const signature = (r: JudgmentRow) =>
    [
      parseInstant(r.publishedAt).toDateString(),
      r.title,
      ...Object.keys(r.byModel)
        .sort()
        .map((m) => `${m}=${r.byModel[m]!.withheld ? "WITHHELD" : r.byModel[m]!.verdict}`),
    ].join("|");
  const folded = new Map<string, JudgmentRow>();
  for (const r of sorted) {
    const head = folded.get(signature(r));
    if (!head) folded.set(signature(r), r);
    else {
      head.articles += 1;
      head.firstPublishedAt = r.publishedAt; // 최신 먼저 훑으므로 뒤에 오는 것이 더 이르다
    }
  }
  return [...folded.values()];
}
