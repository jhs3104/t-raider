import { useEffect, useMemo, useState, type FormEvent, type KeyboardEvent } from "react";
import { api } from "../api/client";
import { sampleCandles } from "../api/sample";
import type { CandleInterval, StockSearchItem, WatchlistItem } from "../api/types";
import { CandleChart, MA_PERIOD } from "../components/CandleChart";
import { VerdictBadge } from "../components/VerdictBadge";
import { ChipGroup, DisconnectedBadge, Empty, ErrorBox, PageHead, Panel, SampleBadge, Segmented, Skeleton } from "../components/ui";
import { changeTone, formatChangeRate, formatClock, formatNumber, formatShortDateTime } from "../lib/format";
import { marketOf } from "../lib/labels";
import { href } from "../lib/router";
import { pickSymbol } from "../lib/symbolSearch";
import { useAction, useApi, type ApiState } from "../lib/useApi";

const COUNTS = [60, 120, 200] as const;
const DEFAULT_SYMBOL = "005930";

export function Instrument({
  symbol: routeSymbol,
  watchlist,
  onWatchlistChange,
}: {
  symbol: string | null;
  watchlist: ApiState<WatchlistItem[]>;
  onWatchlistChange: () => void;
}) {
  const [interval, setInterval] = useState<CandleInterval>("1d");
  const [count, setCount] = useState<number>(120);
  const symbol = routeSymbol ?? watchlist.data?.[0]?.symbol ?? (watchlist.loading ? null : DEFAULT_SYMBOL);

  return (
    <>
      <PageHead title="종목 · 차트">
        <SymbolForm current={symbol} />
      </PageHead>
      {symbol ? (
        <SymbolView
          key={symbol}
          symbol={symbol}
          interval={interval}
          count={count}
          onInterval={setInterval}
          onCount={setCount}
          watchlist={watchlist.data ?? []}
          watchlistSample={watchlist.sample}
          onWatchlistChange={onWatchlistChange}
        />
      ) : (
        <Skeleton height={420} />
      )}
    </>
  );
}

function SymbolForm({ current }: { current: string | null }) {
  const [value, setValue] = useState("");
  const [results, setResults] = useState<StockSearchItem[]>([]);
  const [active, setActive] = useState(0);
  const [notFound, setNotFound] = useState(false);
  const [open, setOpen] = useState(false);

  // 입력을 멈추고 0.2초 뒤에 이름·코드로 찾는다. 서버가 꺼져 있으면 코드 입력만 된다.
  useEffect(() => {
    const q = value.trim();
    if (!q) {
      setResults([]);
      return;
    }
    let cancelled = false;
    const timer = window.setTimeout(() => {
      api
        .searchStocks(q)
        .then((r) => {
          if (cancelled) return;
          setResults(r);
          setActive(0);
        })
        .catch(() => {
          if (!cancelled) setResults([]);
        });
    }, 200);
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [value]);

  const go = (symbol: string) => {
    window.location.hash = href.instrument(symbol);
    setValue("");
    setResults([]);
    setOpen(false);
    setNotFound(false);
  };

  const submit = (e: FormEvent) => {
    e.preventDefault();
    const picked = pickSymbol(value, results, active);
    if (picked) go(picked);
    else if (value.trim()) setNotFound(true);
  };

  const onKeyDown = (e: KeyboardEvent<HTMLInputElement>) => {
    if (!results.length) return;
    if (e.key === "ArrowDown") {
      e.preventDefault();
      setOpen(true);
      setActive((i) => (i + 1) % results.length);
    } else if (e.key === "ArrowUp") {
      e.preventDefault();
      setActive((i) => (i - 1 + results.length) % results.length);
    } else if (e.key === "Escape") {
      setOpen(false);
    }
  };

  const showList = open && results.length > 0;
  return (
    <form onSubmit={submit} className="chips symbol-search" role="search" aria-label="종목 찾기">
      <label className="sr-only" htmlFor="symbol-input">
        종목명이나 코드
      </label>
      <input
        id="symbol-input"
        className="field"
        placeholder={current ? `${current} 대신 다른 종목 (하이닉스, NVDA)` : "종목명이나 코드 (하이닉스, 005930, NVDA)"}
        value={value}
        onChange={(e) => {
          setValue(e.target.value);
          setOpen(true);
          setNotFound(false);
        }}
        onKeyDown={onKeyDown}
        onBlur={() => window.setTimeout(() => setOpen(false), 120)}
        role="combobox"
        aria-expanded={showList}
        aria-controls="symbol-results"
        aria-activedescendant={showList ? `symbol-result-${active}` : undefined}
        aria-invalid={notFound || undefined}
        aria-describedby={notFound ? "symbol-error" : undefined}
        autoComplete="off"
        spellCheck={false}
        style={{ width: 240 }}
      />
      <button type="submit" className="btn">
        열기
      </button>
      {showList ? (
        <ul id="symbol-results" className="symbol-results" role="listbox" aria-label="찾은 종목">
          {results.map((r, i) => (
            <li
              key={`${r.market}:${r.symbol}`}
              id={`symbol-result-${i}`}
              role="option"
              aria-selected={i === active}
              className="symbol-result"
              onMouseDown={(e) => {
                e.preventDefault();
                go(r.symbol);
              }}
              onMouseEnter={() => setActive(i)}
            >
              <span className="symbol-result__name">{r.name}</span>
              <span className="symbol-result__code id">{r.symbol}</span>
              <span className="symbol-result__market">{r.market === "KR" ? "코스피" : "나스닥"}</span>
            </li>
          ))}
        </ul>
      ) : null}
      {notFound ? (
        <span id="symbol-error" className="flag" role="alert" style={{ fontSize: "var(--fs-label)", alignSelf: "center" }}>
          찾는 종목이 없습니다. 코스피·나스닥 주식의 이름이나 코드를 넣어 주세요
        </span>
      ) : null}
    </form>
  );
}

interface ViewProps {
  symbol: string;
  interval: CandleInterval;
  count: number;
  onInterval: (v: CandleInterval) => void;
  onCount: (v: number) => void;
  watchlist: WatchlistItem[];
  watchlistSample: boolean;
  onWatchlistChange: () => void;
}

function SymbolView({ symbol, interval, count, onInterval, onCount, watchlist, watchlistSample, onWatchlistChange }: ViewProps) {
  const data = useApi(() => api.candles(symbol, interval, count), () => sampleCandles(symbol, interval, count), [symbol, interval, count], interval === "1m" ? 60_000 : undefined);
  const [model, setModel] = useState<string>("all");
  const candles = data.data?.candles ?? [];
  const judgments = data.data?.judgments ?? [];
  const models = useMemo(() => Array.from(new Set(judgments.map((j) => j.modelId))), [judgments]);
  const shownJudgments = model === "all" ? judgments : judgments.filter((j) => j.modelId === model);
  const watched = watchlist.find((w) => w.symbol === symbol);
  const last = candles.at(-1);
  const prev = candles.at(-2);
  const rate = last && prev ? last.close / prev.close - 1 : null;
  const market = marketOf(symbol);

  return (
    <>
      <div className="instrument-head">
        <span className="instrument-head__name">{watched?.name ?? <span className="id">{symbol}</span>}</span>
        <span className="muted">
          {watched ? <span className="id">{symbol} · </span> : null}
          {market === "KR" ? "국내" : "미국"}
        </span>
        {last ? (
          <>
            <span className="instrument-head__price num">{formatNumber(last.close, 2)}</span>
            <span className={`num ${changeTone(rate)}`} style={{ fontWeight: 600 }}>
              {formatChangeRate(rate)}
            </span>
            <span className="page-head__meta num">
              {interval === "1d" ? "직전 일봉 종가 대비" : "직전 분봉 대비"} · {formatShortDateTime(last.time)} 봉
            </span>
          </>
        ) : null}
        {data.sample ? <SampleBadge /> : data.disconnected ? <DisconnectedBadge lastLoadedAt={data.loadedAt} /> : null}
        <span style={{ marginLeft: "auto" }}>
          <WatchButton symbol={symbol} watched={!!watched} sample={watchlistSample} onChange={onWatchlistChange} />
        </span>
      </div>

      <Panel
        title="차트"
        meta={data.loadedAt ? `${candles.length}봉 · ${formatClock(data.loadedAt)} 불러옴` : undefined}
        aside={
          <span className="toolbar" style={{ gap: 8 }}>
            <Segmented
              label="봉 간격"
              options={[
                { value: "1d", label: "일봉" },
                { value: "1m", label: "분봉" },
              ]}
              value={interval}
              onChange={onInterval}
            />
            <Segmented label="봉 개수" options={COUNTS.map((c) => ({ value: c, label: `${c}개` }))} value={count} onChange={onCount} />
          </span>
        }
      >
        {data.error ? <ErrorBox message={data.error} onRetry={data.reload} /> : null}
        {data.loading && !data.data ? (
          <Skeleton height={420} />
        ) : candles.length === 0 ? (
          data.error ? null : <div className="chart-empty">
            <Empty title="시세가 없습니다">토스증권 출처가 설정되지 않았거나 종목 코드가 맞지 않습니다. 국내는 6자리 숫자(005930), 미국은 티커(NVDA)로 엽니다.</Empty>
          </div>
        ) : (
          <CandleChart candles={candles} judgments={shownJudgments} interval={interval} label={`${symbol} ${interval === "1d" ? "일봉" : "분봉"} 캔들 차트`} />
        )}
        <div className="legend" style={{ marginTop: 8 }}>
          <span>
            <i className="legend__swatch" style={{ background: "var(--up)" }} />
            상승 봉 · 호재 판정 ▲
          </span>
          <span>
            <i className="legend__swatch" style={{ background: "var(--down)" }} />
            하락 봉 · 악재 판정 ▼
          </span>
          <span>
            <i className="legend__swatch" style={{ background: "var(--muted)" }} />
            중립 · 판단 보류 ●
          </span>
          <span>
            <i className="legend__swatch" style={{ background: "var(--text)", height: 2 }} />
            {MA_PERIOD}봉 이동평균
          </span>
          <span>출처: 토스증권 시세 · 판정 표시는 기사 발행 시각이 속한 봉에 찍음</span>
        </div>
      </Panel>

      <Panel
        title="판정 기록"
        meta={data.loadedAt ? `${shownJudgments.length}건 · ${formatClock(data.loadedAt)} 불러옴` : `${shownJudgments.length}건`}
        aside={
          models.length > 1 ? (
            <ChipGroup label="모델" options={[{ value: "all", label: "전체" }, ...models.map((m) => ({ value: m, label: m }))]} value={model} onChange={setModel} />
          ) : null
        }
      >
        {shownJudgments.length === 0 ? (
          <Empty title="이 종목의 판정 기록이 없습니다">이 종목을 다룬 기사가 수집되고 판정되면 여기에 쌓이고 차트에도 표시됩니다.</Empty>
        ) : (
          <div className="table-wrap">
            <table className="table">
              <thead>
                <tr>
                  <th scope="col">판정</th>
                  <th scope="col">기사</th>
                  <th scope="col">판정 모델</th>
                  <th scope="col">기사 발행</th>
                  <th scope="col">판정 시각</th>
                </tr>
              </thead>
              <tbody>
                {[...shownJudgments]
                  .sort((a, b) => b.publishedAt.localeCompare(a.publishedAt))
                  .map((j) => (
                    <tr key={`${j.articleId}-${j.modelId}-${j.judgedAt}`}>
                      <td>
                        <VerdictBadge judgment={j} />
                      </td>
                      <td style={{ minWidth: 220 }}>{j.title}</td>
                      <td className="id muted">{j.modelId}</td>
                      <td className="num muted" style={{ whiteSpace: "nowrap" }}>
                        {formatShortDateTime(j.publishedAt)}
                      </td>
                      <td className="num muted" style={{ whiteSpace: "nowrap" }}>
                        {formatShortDateTime(j.judgedAt)}
                        {j.late ? <span className="flag"> · 늦은 판정</span> : null}
                      </td>
                    </tr>
                  ))}
              </tbody>
            </table>
          </div>
        )}
        <p className="source-note" style={{ marginTop: 10 }}>
          종목별 적중률은 아직 API가 없어 적중률 화면의 모델별 · 시장별 값으로 봅니다.
        </p>
      </Panel>
    </>
  );
}

function WatchButton({ symbol, watched, sample, onChange }: { symbol: string; watched: boolean; sample: boolean; onChange: () => void }) {
  const [adding, setAdding] = useState(false);
  const [name, setName] = useState("");
  const action = useAction();
  const { busy, error } = action;

  const run = async (fn: () => Promise<unknown>) => {
    if (await action.run(fn)) {
      setAdding(false);
      onChange();
    }
  };

  if (sample) return <span className="page-head__meta">서버에 연결되면 관심 종목을 고칠 수 있습니다</span>;

  if (watched) {
    return (
      <span className="chips" style={{ alignItems: "center" }}>
        {error ? <span className="flag">{error}</span> : null}
        <button type="button" className="btn" disabled={busy} onClick={() => run(() => api.removeFromWatchlist(symbol))}>
          관심 종목에서 빼기
        </button>
      </span>
    );
  }

  if (!adding) {
    return (
      <button type="button" className="btn btn--primary" onClick={() => setAdding(true)}>
        관심 종목에 추가
      </button>
    );
  }

  return (
    <form
      className="chips"
      style={{ alignItems: "center" }}
      onSubmit={(e) => {
        e.preventDefault();
        if (name.trim()) void run(() => api.addToWatchlist({ symbol, market: marketOf(symbol), name: name.trim() }));
      }}
    >
      <label className="sr-only" htmlFor="watch-name">
        종목 이름
      </label>
      <input id="watch-name" className="field" placeholder="종목 이름" value={name} onChange={(e) => setName(e.target.value)} autoFocus style={{ width: 140 }} />
      <button type="submit" className="btn btn--primary" disabled={busy || !name.trim()}>
        추가
      </button>
      <button type="button" className="btn" onClick={() => setAdding(false)}>
        취소
      </button>
      {error ? <span className="flag">{error}</span> : null}
    </form>
  );
}
