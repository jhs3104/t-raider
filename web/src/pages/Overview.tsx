import { Fragment } from "react";
import { api } from "../api/client";
import { sampleNews, sampleOverview } from "../api/sample";
import type { Briefing, IndexQuote, NewsItem, NewsQuery, Overview as OverviewData, SourceStatus, ThemeRow } from "../api/types";
import { IndexCard } from "../components/IndexCard";
import { NewsRow } from "../components/NewsRow";
import { ChipGroup, DisconnectedBadge, Empty, ErrorBox, PageHead, Panel, SampleBadge, Skeleton } from "../components/ui";
import { changeTone, cssPercent, formatChangeRate, formatClock, formatRatio, formatRelativeTime } from "../lib/format";
import { IMPACT_LABEL } from "../lib/labels";
import { href } from "../lib/router";
import { useApi, useNow, useSessionState } from "../lib/useApi";
import { combineDisconnected } from "../lib/apiState";

type Filter = "all" | "positive" | "negative" | "owned" | "kr" | "us";

const FILTERS: { value: Filter; label: string }[] = [
  { value: "all", label: "전체" },
  { value: "positive", label: IMPACT_LABEL.POSITIVE },
  { value: "negative", label: IMPACT_LABEL.NEGATIVE },
  { value: "owned", label: "보유 종목" },
  { value: "kr", label: "국내" },
  { value: "us", label: "미국" },
];

const FILTER_QUERY: Record<Exclude<Filter, "all">, NewsQuery> = {
  positive: { verdict: "POSITIVE" },
  negative: { verdict: "NEGATIVE" },
  owned: { owned: true },
  kr: { market: "KR" },
  us: { market: "US" },
};

const NEWS_SIZE = 10;

export function Overview() {
  const now = useNow();
  const overview = useApi(() => api.overview(), () => sampleOverview(), [], 60_000);
  const data = overview.data;

  return (
    <>
      <PageHead title="시장 개요" asOf={data?.asOf} sample={overview.sample} disconnected={combineDisconnected([overview])} loading={overview.loading} onRefresh={overview.reload} />
      {overview.error ? <ErrorBox message={overview.error} onRetry={overview.reload} /> : null}
      {data ? <Board data={data} now={now} sample={overview.sample} /> : overview.loading ? <BoardSkeleton /> : null}
    </>
  );
}

function Board({ data, now, sample }: { data: OverviewData; now: Date; sample: boolean }) {
  const primaryModel = data.news.find((n) => n.judgment)?.judgment?.modelId ?? null;
  return (
    <>
      <Relay indices={data.indices} />
      <ImpactLine text={data.usImpact.text} asOf={data.asOf} />
      <div className="overview-split">
        <NewsPanel initial={data.news} asOf={data.asOf} now={now} sample={sample} primaryModel={primaryModel} />
        <div className="overview-rail">
          <BriefingPanel briefings={data.briefings} now={now} />
          <ThemePanel themes={data.themes} asOf={data.asOf} />
        </div>
      </div>
      <SourcesLine sources={data.sources} now={now} />
    </>
  );
}

/* ---------- 지수 릴레이 줄: 미국장 → 야간선물 → 국내장 ---------- */

function Relay({ indices }: { indices: IndexQuote[] }) {
  const byId = new Map(indices.map((q) => [q.id, q]));
  const us = (["NASDAQ_COMPOSITE", "SP500", "NASDAQ100"] as const).map((id) => byId.get(id)).filter((q): q is IndexQuote => !!q);
  const night = byId.get("KOSPI200_NIGHT_FUTURES");
  const kr = byId.get("KOSPI");
  return (
    <section className="relay" aria-label="지수: 미국장에서 야간선물, 국내장 순서">
      <span className="relay__leg relay__leg--us">미국장</span>
      <span className="relay__leg relay__leg--night">야간</span>
      <span className="relay__leg relay__leg--kr">국내장</span>
      {us.map((q) => (
        <IndexCard key={q.id} quote={q} />
      ))}
      <Link from={byId.get("NASDAQ_COMPOSITE")} />
      {night ? <IndexCard quote={night} /> : <span />}
      <Link from={night} />
      {kr ? <IndexCard quote={kr} /> : <span />}
    </section>
  );
}

/** 구간 사이 연결선. 앞 구간(나스닥, 야간선물)의 등락 방향 색으로 그린다. */
function Link({ from }: { from: IndexQuote | undefined }) {
  const tone = from?.configured ? changeTone(from.changeRate) : "neutral";
  return (
    <svg className={`relay__link ${tone}`} viewBox="0 0 28 14" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <title>{from?.configured ? `${from.label} ${formatChangeRate(from.changeRate)}` : "앞 구간 데이터 없음"}</title>
      <path d="M2 7h22" />
      <path d="M19.5 2.5 24 7l-4.5 4.5" />
    </svg>
  );
}

/** 미국장 영향 줄. 서버가 준 사실 문장을 그대로 쓰고, 문장 안의 등락률에만 색을 입힌다. */
function ImpactLine({ text, asOf }: { text: string; asOf: string }) {
  const parts = text.split(/([+-]\d+(?:\.\d+)?%)/);
  return (
    <p className="impact">
      <span className="impact__label">미국장 영향</span>
      <span>
        {parts.map((p, i) =>
          /^[+-]\d/.test(p) ? (
            <span key={i} className={`num ${p.startsWith("-") ? "down" : "up"}`} style={{ fontWeight: 600 }}>
              {p}
            </span>
          ) : (
            <Fragment key={i}>{p}</Fragment>
          ),
        )}
      </span>
      <span className="impact__note num">사실만 적음 · {formatClock(asOf)}</span>
    </p>
  );
}

/* ---------- 뉴스 판정 ---------- */

function NewsPanel({ initial, asOf, now, sample, primaryModel }: { initial: NewsItem[]; asOf: string; now: Date; sample: boolean; primaryModel: string | null }) {
  const [filter, setFilter] = useSessionState<Filter>("overview.newsFilter", "all");
  const all = filter === "all";
  // '전체'는 개요 응답의 뉴스를 그대로 쓴다. 다른 필터는 개요와 상관없이 자기 주기로 다시 읽는다
  // (개요가 갱신될 때마다 조건이 바뀐 것으로 보지 않게 initial은 '전체'일 때만 조건에 넣는다).
  const filtered = useApi(
    () => (all ? Promise.resolve(initial) : api.news({ ...FILTER_QUERY[filter], size: NEWS_SIZE })),
    () => (all ? initial : sampleNews(FILTER_QUERY[filter]).slice(0, NEWS_SIZE)),
    [filter, all ? initial : null],
    all ? undefined : 60_000,
  );
  const items = filtered.data ?? (all ? initial : []);
  // 이 패널이 보여 주는 데이터가 예시인지: '전체'면 개요가, 아니면 필터 요청이 예시일 때.
  const panelSample = all ? sample : filtered.sample;
  const label = FILTERS.find((f) => f.value === filter)!.label;
  const updated = all || !filtered.loadedAt ? asOf : filtered.loadedAt;

  return (
    <Panel
      title="뉴스 판정"
      meta={`최근 ${NEWS_SIZE}건 · ${formatClock(updated)} 갱신`}
      aside={
        <span className="chips" style={{ alignItems: "center" }}>
          {panelSample ? <SampleBadge /> : !all && filtered.disconnected ? <DisconnectedBadge lastLoadedAt={filtered.loadedAt} /> : null}
          <a href={href.news}>전체 뉴스</a>
        </span>
      }
    >
      <ChipGroup label="뉴스 필터" hideLabel options={FILTERS} value={filter} onChange={setFilter} />
      {filtered.error ? <ErrorBox message={filtered.error} onRetry={filtered.reload} /> : null}
      {items.length === 0 ? (
        filtered.error ? null : <Empty title={filter === "all" ? "아직 모은 뉴스가 없습니다" : `'${label}' 뉴스가 없습니다`}>
          {filter === "all" ? "한투 뉴스·연합뉴스·DART·SEC EDGAR 출처가 설정되면 수집한 순서대로 여기에 쌓입니다." : "다른 필터를 고르거나 전체를 보세요."}
        </Empty>
      ) : (
        <ul className="news-list" aria-busy={filtered.loading} style={{ marginTop: 6 }}>
          {items.map((n) => (
            <NewsRow key={n.articleId} item={n} now={now} />
          ))}
        </ul>
      )}
      <p className="source-note news-foot">
        호재/악재와 확률은 {primaryModel ? <span className="id">{primaryModel}</span> : "주 판정자"}가 기사 제목·요약만 읽고 낸 판정입니다. 확률이 기준값보다 낮으면 판단 보류로 두고 매매에 쓰지 않습니다. 제목을 누르면 원문이 새 탭에서 열립니다.
        {panelSample ? " 지금은 예시 기사입니다." : ""}
      </p>
    </Panel>
  );
}

/* ---------- 국제 정세 ---------- */

const MAX_BRIEFINGS = 4;

function BriefingPanel({ briefings, now }: { briefings: Briefing[]; now: Date }) {
  const latest = briefings.reduce<string | null>((acc, b) => (!acc || b.generatedAt > acc ? b.generatedAt : acc), null);
  const shown = briefings.slice(0, MAX_BRIEFINGS);
  return (
    <Panel
      title="국제 정세"
      meta={latest ? `${formatRelativeTime(latest, now)} 정리` : undefined}
      aside={briefings.length > MAX_BRIEFINGS ? <a href={href.insight}>{briefings.length}건 모두 보기</a> : <a href={href.insight}>자세히</a>}
    >
      {shown.length === 0 ? (
        <Empty title="아직 정리된 정세가 없습니다">시장 키워드 기사가 모이면 로컬 LLM이 몇 시간마다 금리·환율·유가 등으로 나눠 요약합니다.</Empty>
      ) : (
        <ul className="brief-list">
          {shown.map((b) => (
            <BriefingItem key={b.category} b={b} />
          ))}
        </ul>
      )}
    </Panel>
  );
}

export function BriefingItem({ b, full = false }: { b: Briefing; full?: boolean }) {
  return (
    <li className="brief">
      <div className="brief__head">
        <span className="cat">{b.categoryLabel}</span>
        <span className="impacts">
          <span>
            국내 <b className={toneClass(b.krImpact)}>{IMPACT_LABEL[b.krImpact]}</b>
          </span>
          <span>
            미국 <b className={toneClass(b.usImpact)}>{IMPACT_LABEL[b.usImpact]}</b>
          </span>
        </span>
      </div>
      <p className="ai-note">
        <span className="ai-note__by">
          요약 · <span className="id">{b.modelId}</span>
        </span>
        {b.summary}
      </p>
      {full ? (
        <p className="source-note" style={{ marginTop: 6 }}>
          근거 기사 {b.sourceArticleIds.length}건 · {formatClock(b.generatedAt)} 정리
        </p>
      ) : null}
    </li>
  );
}

function toneClass(i: Briefing["krImpact"]) {
  return i === "POSITIVE" ? "up" : i === "NEGATIVE" ? "down" : "neutral";
}

/* ---------- 눈여겨볼 테마 ---------- */

function ThemePanel({ themes, asOf }: { themes: ThemeRow[]; asOf: string }) {
  const any = themes.some((t) => t.articles7d > 0);
  return (
    <Panel title="눈여겨볼 테마" meta={`최근 7일 · ${formatClock(asOf)} 갱신`} aside={<a href={href.insight}>전체 테마</a>}>
      {themes.length === 0 || !any ? (
        <Empty title="최근 7일 동안 테마로 분류된 기사가 없습니다">기사가 모이면 로컬 LLM이 등록된 테마(AI 반도체, 2차전지 등)로 나눕니다.</Empty>
      ) : (
        <ThemeTable themes={themes} />
      )}
    </Panel>
  );
}

export function ThemeTable({ themes, showSymbols = false }: { themes: ThemeRow[]; showSymbols?: boolean }) {
  return (
    <table className="theme-table">
      <thead>
        <tr>
          <th scope="col">테마</th>
          <th scope="col" className="r">
            기사
          </th>
          <th scope="col" className="r">
            지난주 대비
          </th>
          <th scope="col" className="r">
            호재 비율
          </th>
          {showSymbols ? <th scope="col">관련 종목</th> : null}
        </tr>
      </thead>
      <tbody>
        {themes.map((t) => (
          <tr key={t.themeId} className={t.articles7d === 0 ? "is-quiet" : undefined}>
            <td>{t.name}</td>
            <td className="r num">{t.articles7d}건</td>
            <td className={`r num ${changeTone(t.growth)}`}>{formatChangeRate(t.growth, 0)}</td>
            <td className="r">
              {t.positiveRatio == null ? (
                <span className="muted">—</span>
              ) : (
                <span className="ratio">
                  <span className="num">{formatRatio(t.positiveRatio).replace(".0%", "%")}</span>
                  <span className="ratio__bar" aria-hidden="true">
                    <i style={{ width: cssPercent(t.positiveRatio) }} />
                  </span>
                </span>
              )}
            </td>
            {showSymbols ? (
              <td>
                {t.symbols.length === 0 ? (
                  <span className="muted">—</span>
                ) : (
                  <span className="news-row__symbols" style={{ marginLeft: 0 }}>
                    {t.symbols.map((s) => (
                      <a key={s.symbol} className="sym" href={href.instrument(s.symbol)} title={`${s.name} (${s.symbol}) 차트 보기`}>
                        {s.name}
                      </a>
                    ))}
                  </span>
                )}
              </td>
            ) : null}
          </tr>
        ))}
      </tbody>
    </table>
  );
}

/* ---------- 출처 상태 한 줄 ---------- */

function SourcesLine({ sources, now }: { sources: SourceStatus[]; now: Date }) {
  return (
    <p className="sources-line" aria-label="데이터 출처 상태">
      <span>출처</span>
      {sources.map((s) => (
        <span key={s.name} className="sources-line__item">
          <span className={`dot${s.configured ? " dot--on" : ""}`} aria-hidden="true" />
          {s.name} {s.lastSuccessAt ? <span className="num">{formatRelativeTime(s.lastSuccessAt, now)} 수집</span> : s.configured ? "설정됨" : "미설정"}
        </span>
      ))}
      <a href={href.status}>상태 화면</a>
    </p>
  );
}

function BoardSkeleton() {
  return (
    <div aria-label="불러오는 중" style={{ display: "grid", gap: 16 }}>
      <Skeleton height={104} />
      <Skeleton height={40} />
      <div className="overview-split">
        <Skeleton height={420} />
        <Skeleton height={420} />
      </div>
    </div>
  );
}
