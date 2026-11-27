import { useEffect, useMemo, useRef, useState, type FormEvent, type KeyboardEvent } from "react";
import { api } from "../api/client";
import { sampleCandles } from "../api/sample";
import type { Candle, CandleInterval, Candles, Drawing, DrawingInput, StockSearchItem, WatchlistItem } from "../api/types";
import { ChartJudgmentPanel } from "../components/ChartJudgmentPanel";
import { CandleChart, MA_PERIOD } from "../components/CandleChart";
import { DrawingToolbar } from "../components/DrawingToolbar";
import { summaryParts, type DrawingTool } from "../lib/levels";
import { VerdictBadge } from "../components/VerdictBadge";
import { ChipGroup, DisconnectedBadge, Empty, ErrorBox, PageHead, Panel, SampleBadge, Segmented, Skeleton } from "../components/ui";
import { MANY_ARTICLES, chartJudgmentModel, judgmentRows, judgmentsFromLabel, mergeCandles } from "../lib/chart";
import { changeTone, formatChangeRate, formatClock, formatKrwEquivalent, formatPrice, formatShortDateTime } from "../lib/format";
import { exchangeLabel, marketOf } from "../lib/labels";
import { href } from "../lib/router";
import { pickSymbol } from "../lib/symbolSearch";
import { useAction, useApi, type ApiState } from "../lib/useApi";

const COUNTS = [60, 120, 200] as const;
const DEFAULT_SYMBOL = "005930";
/** 왼쪽으로 스크롤할 때 한 번에 받는 이전 봉 수(서버 한도). */
const OLDER_PAGE = 200;

/** 불러온 최신 봉 묶음에 "어떤 조건으로 읽었는지"를 붙인다. 조건이 바뀐 직후 옛 묶음이 새 조건으로 보이지 않게 한다. */
type Loaded = Candles & { key: string };

/** 왼쪽으로 스크롤해 받은 이전 봉. key가 현재 조건과 다르면 버린다. cursor가 null이면 더 받을 봉이 없다. */
interface Older {
  key: string;
  candles: Candle[];
  cursor: string | null;
}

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
              <span className="symbol-result__market">{exchangeLabel(r.exchange, r.market)}</span>
            </li>
          ))}
        </ul>
      ) : null}
      {notFound ? (
        <span id="symbol-error" className="flag" role="alert" style={{ fontSize: "var(--fs-label)", alignSelf: "center" }}>
          찾는 종목이 없습니다. 코스피·코스닥·나스닥 주식의 이름이나 코드를 넣어 주세요
        </span>
      ) : null}
    </form>
  );
}

/** 원/달러 환율. 글로벌 지표 화면이 쓰는 같은 API의 USD_KRW 값이다. 미국 종목일 때만 읽고, 못 읽으면 null(달러만 보인다). */
function useUsdKrw(enabled: boolean): number | null {
  const [rate, setRate] = useState<number | null>(null);
  useEffect(() => {
    if (!enabled) return;
    let alive = true;
    api
      .globalIndicators()
      .then((g) => {
        if (alive) setRate(g.groups.flatMap((x) => x.indicators).find((i) => i.id === "USD_KRW")?.value ?? null);
      })
      .catch(() => {
        if (alive) setRate(null);
      });
    return () => {
      alive = false;
    };
  }, [enabled]);
  return enabled ? rate : null;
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
  const key = `${symbol}:${interval}:${count}`;
  const data = useApi<Loaded>(
    () => api.candles(symbol, interval, count).then((r) => ({ ...r, key })),
    () => ({ ...sampleCandles(symbol, interval, count), key }),
    [symbol, interval, count],
    interval === "1m" ? 60_000 : undefined,
  );
  const [showAuto, setShowAuto] = useState(true);
  const [tool, setTool] = useState<DrawingTool | null>(null);
  const drawings = useApi<Drawing[]>(
    () => api.drawings(symbol, interval),
    () => [],
    [symbol, interval],
  );
  const drawingAction = useAction();
  const addDrawing = (input: DrawingInput) => {
    // 수평선은 하나 긋고 도구를 끈다. 추세선도 완성하면 끈다.
    setTool(null);
    void drawingAction.run(() => api.addDrawing(symbol, interval, input)).then((ok) => ok && drawings.reload());
  };
  const [model, setModel] = useState<string>("all");
  const [older, setOlder] = useState<Older | null>(null);
  const [loadingOlder, setLoadingOlder] = useState(false);
  const loadingRef = useRef(false);
  const market = marketOf(symbol);
  const usdKrw = useUsdKrw(market === "US");

  const loaded = data.data;
  const olderNow = older && loaded && older.key === loaded.key ? older : null;
  const candles = useMemo(() => (loaded ? mergeCandles(olderNow?.candles ?? [], loaded.candles) : []), [loaded, olderNow]);
  const cursor = olderNow ? olderNow.cursor : (loaded?.nextBefore ?? null);
  const judgments = loaded?.judgments ?? [];
  const models = useMemo(() => Array.from(new Set(judgments.map((j) => j.modelId))), [judgments]);
  const shownJudgments = model === "all" ? judgments : judgments.filter((j) => j.modelId === model);
  // 판정 기록 표: 기사 하나가 한 줄, 모델은 열. 주 판정자를 첫 열에 둔다.
  const tableModels = useMemo(() => {
    const list = model === "all" ? models : models.filter((m) => m === model);
    return [...list].sort((a, b) => Number(b === loaded?.primaryModelId) - Number(a === loaded?.primaryModelId));
  }, [models, model, loaded?.primaryModelId]);
  const rows = useMemo(() => judgmentRows(shownJudgments), [shownJudgments]);
  // 차트 표시는 한 번에 한 모델의 판정만 쓴다. 표에서 모델을 고르면 그 모델, "전체"면 주 판정자.
  const chartModel = chartJudgmentModel(models, model, loaded?.primaryModelId);
  const chartJudgments = useMemo(() => (chartModel ? judgments.filter((j) => j.modelId === chartModel) : []), [judgments, chartModel]);
  const judgmentsFrom = judgmentsFromLabel(loaded?.judgmentsFrom, candles, interval, market);
  const watched = watchlist.find((w) => w.symbol === symbol);
  const name = watched?.name ?? loaded?.name ?? null;
  const last = candles.at(-1);
  const prev = candles.at(-2);
  const rate = last && prev ? last.close / prev.close - 1 : null;
  const sample = data.sample;

  // 왼쪽 끝 근처로 스크롤하면 더 이전 봉을 받아 앞에 붙인다. 한 번에 하나만, 더 받을 봉이 없으면(cursor=null) 멈춘다.
  const latest = useRef({ key: "", cursor: null as string | null, sample: false });
  latest.current = { key: loaded?.key ?? "", cursor, sample };
  const loadOlder = () => {
    const { key: forKey, cursor: from, sample: isSample } = latest.current;
    if (loadingRef.current || !forKey || from == null) return;
    loadingRef.current = true;
    setLoadingOlder(true);
    const page = isSample ? Promise.resolve(sampleCandles(symbol, interval, OLDER_PAGE, new Date(), from)) : api.candles(symbol, interval, OLDER_PAGE, from);
    page
      .then((r) => {
        if (latest.current.key !== forKey) return; // 그 사이 종목·간격이 바뀌었다
        setOlder((prevOlder) => ({
          key: forKey,
          candles: mergeCandles(r.candles, prevOlder?.key === forKey ? prevOlder.candles : []),
          cursor: r.candles.length === 0 ? null : (r.nextBefore ?? null),
        }));
      })
      .catch(() => {
        // 실패하면 다음에 다시 스크롤할 때 같은 cursor로 다시 시도한다.
      })
      .finally(() => {
        loadingRef.current = false;
        setLoadingOlder(false);
      });
  };

  return (
    <>
      <div className="instrument-head">
        <span className="instrument-head__name">{name ?? <span className="id">{symbol}</span>}</span>
        <span className="muted">
          {name ? <span className="id">{symbol} · </span> : null}
          {exchangeLabel(loaded?.exchange, market)}
        </span>
        {last ? (
          <>
            <span className="instrument-head__price num">{formatPrice(last.close, market)}</span>
            {market === "US" && formatKrwEquivalent(last.close, usdKrw) ? <span className="muted num">{formatKrwEquivalent(last.close, usdKrw)}</span> : null}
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
          <CandleChart
            candles={candles}
            judgments={chartJudgments}
            judgmentModelId={chartModel}
            interval={interval}
            market={market}
            resetKey={loaded?.key ?? key}
            onNeedOlder={loadOlder}
            loadingOlder={loadingOlder}
            levels={loaded?.levels}
            showAuto={showAuto}
            drawings={drawings.data ?? []}
            tool={tool}
            onDraw={addDrawing}
            label={`${name ?? symbol} ${interval === "1d" ? "일봉" : "분봉"} 캔들 차트`}
          />
        )}
        {candles.length > 0 && chartModel ? (
          <p className="source-note">
            AI 판정 · 차트 표시: <span className="id">{chartModel}</span> 판정
            {chartModel === loaded?.primaryModelId ? " (주 판정자)" : ""}
            {models.length > 1 ? " · 다른 모델은 판정 기록에서 고름" : ""}
            {judgmentsFrom ? ` · 기사가 많아 판정 표시는 ${judgmentsFrom}부터` : ""}
          </p>
        ) : null}
        {candles.length > 0 ? (
          <DrawingToolbar
            tool={tool}
            onTool={setTool}
            showAuto={showAuto}
            onShowAuto={setShowAuto}
            drawings={drawings.data ?? []}
            onRemove={(id) => void drawingAction.run(() => api.removeDrawing(symbol, id)).then((ok) => ok && drawings.reload())}
            onClear={() => void drawingAction.run(() => api.clearDrawings(symbol, interval)).then((ok) => ok && drawings.reload())}
            market={market}
            disabledReason={sample ? "서버에 연결되면 선을 그릴 수 있습니다" : null}
            busy={drawingAction.busy}
            error={drawingAction.error}
          />
        ) : null}
        {showAuto && loaded?.levels ? (
          <p className="source-note" style={{ marginTop: 6 }}>
            {summaryParts(loaded.levels.summary, market).join(" · ")}
          </p>
        ) : null}
        <div className="legend-groups">
          <div className="legend" role="group" aria-label="사실: 시세와 계산한 선">
            <b className="legend__title">사실</b>
            <span>
              <i className="legend__swatch" style={{ background: "var(--up)" }} />
              상승 봉
            </span>
            <span>
              <i className="legend__swatch" style={{ background: "var(--down)" }} />
              하락 봉
            </span>
            <span>
              <i className="legend__swatch" style={{ background: "var(--text)", height: 2 }} />
              {MA_PERIOD}봉 이동평균
            </span>
            <span>
              <i className="legend__swatch legend__swatch--dash" />
              자동 선: 고점·저점에서 계산한 지지·저항선과 추세선
            </span>
            <span>출처: 토스증권 시세</span>
          </div>
          <div className="legend" role="group" aria-label="내가 입력한 것">
            <b className="legend__title">내 입력</b>
            <span>
              <i className="legend__swatch" style={{ background: "var(--accent)" }} />내 선 (직접 그은 선)
            </span>
          </div>
          <div className="legend" role="group" aria-label="AI 판정 표시">
            <b className="legend__title">AI 판정</b>
            <span>
              <span className="up">▲</span> 호재
            </span>
            <span>
              <span className="down">▼</span> 악재
            </span>
            <span>기사 발행 시각이 속한 봉에 방향별로 하나, 큰 화살표는 {MANY_ARTICLES}건 이상</span>
            <span>봉에 마우스를 올리면 건수와 제목</span>
          </div>
        </div>
      </Panel>

      <ChartJudgmentPanel symbol={symbol} market={market} sample={sample} hasCandles={candles.length > 0} />

      <Panel
        title="판정 기록"
        meta={`기사 ${new Set(shownJudgments.map((j) => j.articleId)).size}건 · 판정 ${shownJudgments.length}건${data.loadedAt ? ` · ${formatClock(data.loadedAt)} 불러옴` : ""}`}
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
                  <th scope="col">기사</th>
                  {tableModels.map((m) => (
                    <th scope="col" key={m} className="id">
                      {m}
                      {m === loaded?.primaryModelId ? " (주 판정자)" : ""}
                    </th>
                  ))}
                  <th scope="col">기사 발행</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((r) => (
                  <tr key={r.key}>
                    <td style={{ minWidth: 220 }}>
                      {r.title}
                      {r.articles > 1 ? <span className="flag"> · 같은 제목 {r.articles}건</span> : null}
                    </td>
                    {tableModels.map((m) => {
                      const j = r.byModel[m];
                      return (
                        <td key={m} style={{ whiteSpace: "nowrap" }}>
                          {j ? <VerdictBadge judgment={j} /> : <span className="muted">판정 없음</span>}
                          {j?.late ? <span className="flag"> · 늦은 판정</span> : null}
                        </td>
                      );
                    })}
                    <td className="num muted" style={{ whiteSpace: "nowrap" }}>
                      {r.articles > 1 ? `${formatShortDateTime(r.firstPublishedAt)} ~ ` : ""}
                      {formatShortDateTime(r.publishedAt)}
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
