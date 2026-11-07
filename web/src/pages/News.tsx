import { useState } from "react";
import { api } from "../api/client";
import { sampleNews } from "../api/sample";
import type { MarketCode, NewsQuery } from "../api/types";
import { NewsRow } from "../components/NewsRow";
import { ChipGroup, Empty, ErrorBox, PageHead, Panel, Skeleton, Toggle } from "../components/ui";
import { formatClock } from "../lib/format";
import { useApi, useNow, useSessionState } from "../lib/useApi";
import { combineDisconnected } from "../lib/apiState";

type VerdictFilter = "all" | NonNullable<NewsQuery["verdict"]>;
type MarketFilter = "all" | MarketCode;

const PAGE_SIZE = 30;

export function News() {
  const now = useNow();
  const [verdict, setVerdict] = useSessionState<VerdictFilter>("news.verdict", "all");
  const [market, setMarket] = useSessionState<MarketFilter>("news.market", "all");
  const [owned, setOwned] = useSessionState("news.owned", false);
  const [page, setPage] = useState(0);

  const q: NewsQuery = {
    verdict: verdict === "all" ? undefined : verdict,
    market: market === "all" ? undefined : market,
    owned: owned || undefined,
    page,
    size: PAGE_SIZE,
  };
  const news = useApi(() => api.news(q), () => (page === 0 ? sampleNews(q) : []), [verdict, market, owned, page], 120_000);
  const items = news.data ?? [];

  const change = <T,>(set: (v: T) => void) => (v: T) => {
    set(v);
    setPage(0);
  };

  return (
    <>
      <PageHead title="뉴스 · 호재/악재" asOf={news.loadedAt} asOfLabel="불러옴" sample={news.sample} disconnected={combineDisconnected([news])} loading={news.loading} onRefresh={news.reload} />
      <Panel
        title="뉴스와 판정"
        meta={news.loadedAt ? `${page + 1}쪽 · 쪽마다 ${PAGE_SIZE}건 · ${formatClock(news.loadedAt)} 갱신` : undefined}
      >
        <div className="toolbar" style={{ marginBottom: 6 }}>
          <ChipGroup
            label="판정"
            options={[
              { value: "all", label: "전체" },
              { value: "POSITIVE", label: "호재" },
              { value: "NEGATIVE", label: "악재" },
              { value: "WITHHELD", label: "판단 보류" },
            ]}
            value={verdict}
            onChange={change(setVerdict)}
          />
          <ChipGroup
            label="시장"
            options={[
              { value: "all", label: "전체" },
              { value: "KR", label: "국내" },
              { value: "US", label: "미국" },
            ]}
            value={market}
            onChange={change(setMarket)}
          />
          <Toggle label="보유 종목만" checked={owned} onChange={change(setOwned)} />
        </div>
        {news.error ? <ErrorBox message={news.error} onRetry={news.reload} /> : null}
        {news.loading && !news.data ? (
          <div style={{ display: "grid", gap: 10, marginTop: 10 }}>
            {Array.from({ length: 6 }, (_, i) => (
              <Skeleton key={i} height={52} />
            ))}
          </div>
        ) : items.length === 0 ? (
          news.error ? null : <Empty title={page > 0 ? "이 쪽에는 뉴스가 없습니다" : "조건에 맞는 뉴스가 없습니다"}>
            {page > 0 ? "앞 쪽으로 돌아가세요." : "필터를 줄이거나 전체를 보세요. 판정 필터는 주 판정자의 판정 기준입니다."}
          </Empty>
        ) : (
          <ul className="news-list" aria-busy={news.loading}>
            {items.map((n) => (
              <NewsRow key={n.articleId} item={n} now={now} showOthers />
            ))}
          </ul>
        )}
        <div className="toolbar news-foot" style={{ justifyContent: "space-between" }}>
          <p className="source-note">
            판정 배지는 주 판정자, &lsquo;다른 모델&rsquo;은 같은 기사를 받은 나머지 판정 모델입니다. 근거 문장은 로컬 LLM이 쓴 것이며 그 모델 이름을 함께 적습니다. 원문은 제목을 누르면 새 탭에서 열립니다.
          </p>
          <div className="chips">
            <button type="button" className="btn" disabled={page === 0 || news.loading} onClick={() => setPage((p) => Math.max(0, p - 1))}>
              이전 쪽
            </button>
            <button type="button" className="btn" disabled={items.length < PAGE_SIZE || news.loading} onClick={() => setPage((p) => p + 1)}>
              다음 쪽
            </button>
          </div>
        </div>
      </Panel>
    </>
  );
}
