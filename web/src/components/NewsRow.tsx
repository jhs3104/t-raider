import type { NewsItem } from "../api/types";
import { formatRelativeTime, formatShortDateTime } from "../lib/format";
import { SOURCE_TYPE_LABEL, reasonAuthor } from "../lib/labels";
import { href } from "../lib/router";
import { VerdictBadge } from "./VerdictBadge";

interface Props {
  item: NewsItem;
  now: Date;
  /** 다른 판정 모델의 판정도 보인다(뉴스 화면). */
  showOthers?: boolean;
}

/**
 * 뉴스 한 줄. 왼쪽은 AI 판정(배지와 판정 모델), 오른쪽은 사실(제목, 종목, 출처, 시각).
 * 제목과 근거는 신뢰할 수 없는 외부 입력이라 React가 글자로만 넣는다(HTML로 해석하지 않는다).
 */
export function NewsRow({ item, now, showOthers = false }: Props) {
  const j = item.judgment;
  const author = reasonAuthor(item);
  const ownedOne = item.owned && item.symbols.length === 1;
  const link = item.url ? safeUrl(item.url) : undefined;
  const source = item.publisher && item.publisher !== SOURCE_TYPE_LABEL[item.sourceType] ? `${SOURCE_TYPE_LABEL[item.sourceType]} · ${item.publisher}` : SOURCE_TYPE_LABEL[item.sourceType];

  return (
    <li className="news-row">
      <div className="news-row__judge">
        <VerdictBadge judgment={j} />
        {j ? (
          <span className="news-row__model id" title={`판정 모델 ${j.modelId}`}>
            {j.modelId}
          </span>
        ) : null}
      </div>
      <div>
        {link ? (
          <a className="news-row__title" href={link} target="_blank" rel="noopener noreferrer">
            {item.title}
            <span className="sr-only"> (원문, 새 탭에서 열림)</span>
          </a>
        ) : (
          <span className="news-row__title">{item.title}</span>
        )}
        {item.symbols.length > 0 ? (
          <span className="news-row__symbols">
            {item.symbols.map((s) => (
              // API는 기사 단위로만 보유 여부를 준다. 종목이 하나일 때만 그 종목에 보유 표시를 붙인다.
              <a key={s.symbol} className={`sym${ownedOne ? " sym--own" : ""}`} href={href.instrument(s.symbol)} title={`${s.name} (${s.symbol}) 차트 보기`}>
                {s.name}
                {ownedOne ? " · 보유" : ""}
              </a>
            ))}
            {item.owned && !ownedOne ? <span className="sym sym--own">보유 종목 관련</span> : null}
          </span>
        ) : null}
        <p className="news-row__meta">
          <span>{source}</span>
          {!link ? <span>원문 링크 없음{item.publisher ? ` · ${item.publisher}` : ""}</span> : null}
          <time dateTime={item.publishedAt} title={formatShortDateTime(item.publishedAt)}>
            {formatRelativeTime(item.publishedAt, now)}
          </time>
          {j?.withheld ? <span>확률이 기준값보다 낮아 매매에 쓰지 않음</span> : null}
          {j?.late ? (
            <span className="flag" title="발행 후 6시간이 지나서 한 판정. 매매에 쓰지 않는다">
              늦은 판정
            </span>
          ) : null}
        </p>
        {j?.reason ? (
          <p className="ai-note">
            <span className="ai-note__by">
              근거 · <span className="id">{author}</span>
            </span>
            {j.reason}
          </p>
        ) : null}
        {showOthers && item.otherJudgments.length > 0 ? (
          <div className="others" aria-label="다른 판정 모델">
            <span>다른 모델</span>
            {item.otherJudgments.map((o) => (
              <span key={o.modelId} className="others__item">
                <span className="id">{o.modelId}</span>
                <VerdictBadge judgment={o} />
                {o.late ? <span className="flag">늦은 판정</span> : null}
              </span>
            ))}
          </div>
        ) : null}
      </div>
    </li>
  );
}

/** http(s) 주소만 링크로 쓴다. 그 밖(javascript: 등)은 빈 링크로 막는다. */
function safeUrl(url: string): string | undefined {
  try {
    const u = new URL(url);
    return u.protocol === "http:" || u.protocol === "https:" ? u.href : undefined;
  } catch {
    return undefined;
  }
}
