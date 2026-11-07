import type { GlobalIndicator } from "../api/types";
import { formatIndicatorChange, formatIndicatorValue, indicatorFootnote, indicatorTime, indicatorTone, seriesSpan, trendSpan } from "../lib/sparkline";
import { Sparkline } from "./Sparkline";

/**
 * 글로벌 지표 카드 하나: 이름과 값의 시각, 현재값, 등락(부호와 색), 추세선, 출처·분봉/일별·추세선 기간·대신 쓴 ETF 메모.
 * 출처가 꺼져 있으면 "출처 미설정", 출처는 있는데 값을 받지 못했으면 "데이터 없음"을 값 자리에 적는다.
 */
export function IndicatorCard({ indicator: it, now }: { indicator: GlobalIndicator; now: Date }) {
  const head = (time: string | null) => (
    <div className="ind-card__head">
      <h3 className="ind-card__name" title={it.label}>
        {it.label}
      </h3>
      <div className="ind-card__meta">
        {it.statusLabel ? (
          <span className={`status-chip${it.status === "OPEN" ? " status-chip--open" : ""}`}>{it.statusLabel}</span>
        ) : null}
        {time && it.asOf ? (
          <time className="ind-card__time num" dateTime={it.asOf}>
            {time}
          </time>
        ) : null}
      </div>
    </div>
  );

  if (!it.configured) {
    const foot = it.note ? `${it.note} · 출처를 설정하면 표시` : "출처를 설정하면 표시";
    return (
      <article className="ind-card ind-card--off">
        {head(null)}
        <p className="ind-card__state">출처 미설정</p>
        <p className="ind-card__foot">{foot}</p>
      </article>
    );
  }

  if (it.value == null) {
    const foot = indicatorFootnote(it.source, null, it.note);
    return (
      <article className="ind-card ind-card--off">
        {head(null)}
        <p className="ind-card__state">데이터 없음</p>
        <p className="ind-card__foot">{foot}</p>
      </article>
    );
  }

  // 글자에 적힌(반올림한) 등락으로 색을 정해 부호와 색이 늘 같다.
  const tone = indicatorTone(it.change, it.changeRate, it.unit, it.value);
  const foot = indicatorFootnote(it.source, it.granularity, it.note, trendSpan(it.series));
  return (
    <article className="ind-card">
      {head(it.asOf ? indicatorTime(it.asOf, now) : null)}
      <p className="ind-card__quote">
        <span className="ind-card__value num">{formatIndicatorValue(it.value, it.unit)}</span>
        <span className={`ind-card__change num ${tone}`}>{formatIndicatorChange(it.change, it.changeRate, it.unit, it.value)}</span>
      </p>
      <Sparkline values={it.series.map((p) => p.value)} tone={tone} label={seriesSpan(it.series, now)} />
      <p className="ind-card__foot">{foot}</p>
    </article>
  );
}
