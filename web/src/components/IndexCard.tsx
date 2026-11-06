import type { IndexQuote } from "../api/types";
import { changeTone, formatChange, formatChangeRate, formatClock, formatNumber } from "../lib/format";

/** 지수 카드 하나: 이름, 장 상태, 값, 등락, 등락률, 출처와 갱신 시각. 차트는 넣지 않는다(설계 11절). */
export function IndexCard({ quote }: { quote: IndexQuote }) {
  const status = quote.statusLabel ? (
    <span className={`status-chip${quote.status === "OPEN" ? " status-chip--open" : ""}`}>{quote.statusLabel}</span>
  ) : null;

  if (!quote.configured) {
    return (
      <article className="index-card index-card--off" aria-label={`${quote.label}: 출처 미설정`}>
        <div className="index-card__head">
          <span className="index-card__name">{quote.label}</span>
        </div>
        <p className="index-card__value">출처 미설정</p>
        <p className="index-card__foot" title="이 지수를 내주는 출처의 키가 비어 있습니다">
          키를 넣으면 표시
        </p>
      </article>
    );
  }

  const tone = changeTone(quote.changeRate ?? quote.change);
  const updated = quote.asOf ? `${quote.source} · ${formatClock(quote.asOf)}` : quote.source;
  return (
    <article className="index-card" aria-label={`${quote.label} ${formatNumber(quote.value, 2)}, ${formatChangeRate(quote.changeRate)}`}>
      <div className="index-card__head">
        <span className="index-card__name" title={quote.label}>
          {quote.label}
        </span>
        {status}
      </div>
      {quote.value == null ? (
        <p className="index-card__value muted">데이터 없음</p>
      ) : (
        <>
          <p className="index-card__value num">{formatNumber(quote.value, 2)}</p>
          <p className={`index-card__change num ${tone}`}>
            <span>{formatChange(quote.change, 2)}</span>
            <span>{formatChangeRate(quote.changeRate)}</span>
          </p>
        </>
      )}
      <p className="index-card__foot" title={`출처 ${updated}`}>
        {updated}
      </p>
    </article>
  );
}
