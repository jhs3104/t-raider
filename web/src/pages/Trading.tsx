import { Fragment, useEffect, useId, useState, type FormEvent } from "react";
import { ApiError, ApiUnreachable, api } from "../api/client";
import {
  sampleBacktest,
  sampleClosedTrades,
  sampleRollingBacktest,
  sampleSignalScores,
  sampleGoLiveGate,
  sampleTradingLimits,
  sampleTradingOrders,
  sampleTradingPositions,
  sampleTradingStatus,
} from "../api/sample";
import type { BacktestSummary, RollingBacktestRun, SignalScoreRun, GoLiveGate, KillAction, TradingLimits, TradingOrder, TradingStatus, WatchlistItem } from "../api/types";
import { ChartSignalMeasurement } from "../components/ChartSignalMeasurement";
import { Empty, ErrorBox, PageHead, Panel, SampleBadge, Skeleton } from "../components/ui";
import { combineDisconnected } from "../lib/apiState";
import {
  KILL_LEVEL_LABEL,
  defaultBacktestRange,
  describeCriterion,
  equityPath,
  formatAgeSeconds,
  formatKrw,
  killSourceLabel,
  lossUsage,
  orderKindLabel,
  orderStatusLabel,
  rejectionLabel,
  exitPolicyLabel,
  pathLabel,
  scanProgressText,
  selectionRuleText,
  levelGapPct,
  formatGapPct,
  sideLabel,
  staleLabel,
  topRejections,
  usageRatio,
} from "../lib/trading";
import { cssPercent, formatNumber, formatPrice, formatRatio, formatRelativeTime, formatShortDateTime, changeTone } from "../lib/format";
import { href } from "../lib/router";
import { useApi, useNow, type ApiState } from "../lib/useApi";

const STATUS_MS = 10_000;
const REST_MS = 30_000;

/** 자동매매 화면(모의 모드). 이 화면에는 주문을 내는 버튼이 없다. 쓰기는 비상 정지와 백테스트뿐이다. */
export function Trading({ watchlist }: { watchlist: ApiState<WatchlistItem[]> }) {
  const status = useApi(() => api.tradingStatus(), () => sampleTradingStatus(), [], STATUS_MS);
  const limits = useApi(() => api.tradingLimits(), () => sampleTradingLimits(), [], REST_MS);
  const positions = useApi(() => api.tradingPositions(), () => sampleTradingPositions(), [], REST_MS);
  const orders = useApi(() => api.tradingOrders(50), () => sampleTradingOrders(), [], REST_MS);
  const closed = useApi(() => api.tradingClosedTrades(), () => sampleClosedTrades(), [], REST_MS);
  const gate = useApi(() => api.goLiveGate(), () => sampleGoLiveGate(), [], REST_MS);
  const backtest = useApi<BacktestSummary | null>(() => api.latestBacktest().then((b) => b ?? null), () => sampleBacktest(), [], REST_MS);

  // 측정 결과는 몇 분씩 걸려 드물게 바뀌므로 주기적으로 다시 읽지 않는다.
  const signalScores = useApi<SignalScoreRun | null>(() => api.latestSignalScores().then((r) => r ?? null), () => sampleSignalScores(), []);
  const rolling = useApi<RollingBacktestRun | null>(() => api.latestRollingBacktest().then((r) => r ?? null), () => sampleRollingBacktest(), []);

  const all = [status, limits, positions, orders, closed, gate, backtest, signalScores, rolling];
  const anySample = all.some((s) => s.sample);
  const names = useSymbolNames(
    [...(positions.data ?? []).map((p) => p.symbol), ...(orders.data ?? []).map((o) => o.symbol), ...(closed.data ?? []).map((t) => t.symbol), ...(backtest.data?.trades ?? []).map((t) => t.symbol)],
    watchlist.data,
  );
  const reloadAll = () => all.forEach((s) => s.reload());

  return (
    <>
      <PageHead title="자동매매 (모의)" asOf={status.loadedAt} asOfLabel="불러옴" disconnected={combineDisconnected(all)} loading={status.loading} onRefresh={reloadAll}>
        {anySample ? <SampleBadge /> : null}
      </PageHead>

      {status.error ? <ErrorBox message={status.error} onRetry={status.reload} /> : null}
      {status.data ? <ModeBanner status={status.data} sample={status.sample} /> : status.loading ? <Skeleton height={120} /> : null}
      <div className="tr-cols">
        <div className="tr-cols__col">
          {status.data ? <KillSwitchPanel status={status.data} sample={status.sample} onChanged={status.reload} /> : null}
          {status.data ? <SelectionPanel status={status.data} /> : null}
          <LimitsPanel limits={limits} />
        </div>
        <div className="tr-cols__col">
          <GatePanel gate={gate} />
        </div>
      </div>
      <PositionsPanel positions={positions} names={names} />
      <OrdersPanel orders={orders} names={names} />
      <ClosedPanel closed={closed} names={names} />
      <BacktestPanel latest={backtest} names={names} sample={backtest.sample} />
      <ChartSignalMeasurement scores={signalScores} rolling={rolling} />
    </>
  );
}

// ---------- 종목 이름 ----------

const nameCache = new Map<string, string>();

/** 관심 종목 이름을 먼저 쓰고, 없는 종목은 종목 검색 API로 한 번씩 찾아 둔다. */
function useSymbolNames(symbols: string[], watchlist: WatchlistItem[] | null): (symbol: string) => string | null {
  const [, bump] = useState(0);
  const key = [...new Set(symbols)].sort().join(",");
  const watched = new Map((watchlist ?? []).map((w) => [w.symbol, w.name]));
  useEffect(() => {
    let alive = true;
    const missing = key.split(",").filter((s) => s && !watched.has(s) && !nameCache.has(s)).slice(0, 12);
    for (const s of missing) {
      nameCache.set(s, "");
      api
        .searchStocks(s, 5)
        .then((rows) => {
          const hit = rows.find((r) => r.symbol.toUpperCase() === s.toUpperCase());
          if (hit) nameCache.set(s, hit.name);
          if (alive) bump((n) => n + 1);
        })
        .catch(() => nameCache.delete(s));
    }
    return () => {
      alive = false;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key]);
  return (symbol) => watched.get(symbol) ?? (nameCache.get(symbol) || null);
}

function SymbolCell({ symbol, names }: { symbol: string; names: (s: string) => string | null }) {
  const name = names(symbol);
  return (
    <a className="tr-sym" href={href.instrument(symbol)}>
      {name ? <span>{name}</span> : null}
      <span className="id">{symbol}</span>
    </a>
  );
}

const money = (v: number | null | undefined, market: "KR" | "US") => (v == null ? "—" : formatPrice(v, market));

function PnlText({ value }: { value: number }) {
  return <span className={`num ${changeTone(value)}`}>{formatKrw(value, true)}</span>;
}

// ---------- 1. 모드 배너 ----------

function ModeBanner({ status, sample }: { status: TradingStatus; sample: boolean }) {
  const now = useNow();
  const stale = Object.entries(status.staleInputs).filter(([, v]) => v);
  const noBeat = status.heartbeatAt == null;
  const calm = status.engineAlive && stale.length === 0 && status.alerts.length === 0 && !status.entriesDisabledReason;
  return (
    <section className={`tr-banner${calm ? " tr-banner--calm" : ""}`} aria-label="매매 모드와 엔진 상태">
      <div className="tr-banner__mode">
        <strong>모의 매매 · 실제 주문 없음</strong>
        <span>이 화면의 주문은 모의 체결이며 실제보다 낙관적입니다. 실거래는 통과 기준을 넘기 전에는 켜지 않습니다.</span>
      </div>
      <dl className="tr-banner__facts">
        <div>
          <dt>엔진</dt>
          <dd>
            <span className="state">
              <span className={`dot${status.engineAlive ? " dot--on" : " dot--off"}`} aria-hidden="true" />
              {status.engineAlive ? "돌아가는 중" : noBeat ? "심장박동 없음" : "멈춤"}
            </span>
            {noBeat ? null : <span className="muted num"> · 심장박동 {formatAgeSeconds(status.heartbeatAgeSeconds)}</span>}
          </dd>
        </div>
        <div>
          <dt>규칙 버전</dt>
          <dd className="id" title={status.rulesHash ?? undefined}>
            {status.rulesVersion ?? "—"}
          </dd>
        </div>
        <div>
          <dt>마지막 순환</dt>
          <dd className="num">{status.lastCycleAt ? <span title={formatShortDateTime(status.lastCycleAt)}>{formatRelativeTime(status.lastCycleAt, now)}</span> : "기록 없음"}</dd>
        </div>
        <div>
          <dt>토스 시세</dt>
          <dd>{status.tossConfigured == null ? "알 수 없음" : status.tossConfigured ? "설정됨" : <span className="flag">키 없음</span>}</dd>
        </div>
      </dl>
      {status.lastCycleSummary ? <p className="tr-banner__line">순환 요약: {status.lastCycleSummary}</p> : null}
      {stale.length > 0 ? (
        <p className="tr-banner__line tr-warn" role="status">
          오래된 입력: {stale.map(([k]) => staleLabel(k)).join(", ")}. 해당 입력이 필요한 규칙은 진입하지 않습니다.
        </p>
      ) : null}
      {status.entriesDisabledReason ? <p className="tr-banner__line tr-warn">신규 매수 꺼짐: {status.entriesDisabledReason}</p> : null}
      {status.alerts.length > 0 ? (
        <ul className="tr-alerts" role="alert">
          {status.alerts.map((a) => (
            <li key={a}>{a}</li>
          ))}
        </ul>
      ) : null}
      {!status.engineAlive && !sample ? (
        <Empty title="매매 엔진이 돌고 있지 않습니다">
          <p>
            {noBeat ? "엔진이 남긴 심장박동 기록이 아직 없습니다." : "심장박동이 90초 넘게 없습니다."} 엔진은 앱과 별도 프로그램입니다. 상시 서비스로 쓰려면 <span className="id">scripts/macos/deploy.sh</span>와 <span className="id">scripts/macos/install-services.sh</span>를 실행하고, 개발 중에는{" "}
            <span className="id">scripts/run-engine.sh</span>를 실행합니다. 엔진이 멈춰 있는 동안에는 아래 표가 마지막으로 기록된 값입니다.
          </p>
        </Empty>
      ) : null}
    </section>
  );
}

// ---------- 2. 비상 정지 ----------

function KillSwitchPanel({ status, sample, onChanged }: { status: TradingStatus; sample: boolean; onChanged: () => void }) {
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<{ level: TradingStatus["killLevel"]; text: string } | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [confirming, setConfirming] = useState(false);
  const [typed, setTyped] = useState("");
  const confirmId = useId();
  const level = status.killLevel;
  const stopped = level !== "NONE";
  const source = killSourceLabel(status.killSwitchSource);
  const requested = status.requestedKillLevel;
  // file+db, engine(file)처럼 정지 파일이 섞인 출처도 정지 파일이다.
  const fromFile = (status.killSwitchSource ?? "").includes("file");

  async function send(action: KillAction, confirm: boolean) {
    setBusy(true);
    setError(null);
    try {
      const next = await api.setKillSwitch(action, confirm);
      setMessage({ level: next.killLevel, text: `${KILL_LEVEL_LABEL[next.killLevel]} 상태입니다.${next.killLevel !== "NONE" ? "" : " 정지를 풀었습니다."}` });
      setConfirming(false);
      setTyped("");
      onChanged();
    } catch (e) {
      setError(e instanceof ApiUnreachable ? "서버에 연결하지 못했습니다. 정지 요청은 전달되지 않았습니다." : e instanceof ApiError ? e.message : "실패했습니다");
    } finally {
      setBusy(false);
    }
  }

  return (
    <Panel title="비상 정지" meta={sample ? "예시 데이터라 눌러도 서버에 영향이 없습니다" : undefined}>
      <div className="tr-kill">
        <div className={`tr-kill__level tr-kill__level--${level.toLowerCase()}`}>
          <span className="tr-kill__label">현재 단계</span>
          <strong>{KILL_LEVEL_LABEL[level]}</strong>
          {source ? <span className="muted">출처: {source}</span> : null}
          {status.killSwitchReason ? <span className="muted">사유: {status.killSwitchReason}</span> : null}
          {status.engineKillLevel && status.engineKillLevel !== requested ? (
            <span className="muted">엔진이 최근 순환에서 본 단계: {KILL_LEVEL_LABEL[status.engineKillLevel]}</span>
          ) : null}
        </div>
        <div className="tr-kill__actions">
          <button type="button" className="btn" disabled={busy || sample || requested !== "NONE"} onClick={() => void send("PAUSE_ENTRIES", false)}>
            신규 매수 중지
          </button>
          <button type="button" className="btn btn--danger" disabled={busy || sample} onClick={() => void send("HALT", false)}>
            전체 정지
          </button>
          <button type="button" className="btn" disabled={busy || sample || !stopped || fromFile} aria-expanded={confirming} aria-controls={confirmId} onClick={() => setConfirming((v) => !v)}>
            재개
          </button>
        </div>
      </div>
      <ul className="tr-kill__help">
        <li>
          <b>신규 매수 중지</b>: 새 진입만 막습니다. 보유 종목의 청산과 보호 주문은 계속 돕니다.
        </li>
        <li>
          <b>전체 정지</b>: 진입과 청산 모두 멈춥니다. 살아 있는 주문은 보호 주문까지 모두 취소하고, 자동으로 팔지 않습니다. 재개하면 빠진 보호 주문을 다시 겁니다.
        </li>
        <li>
          <b>재개</b>: 정지를 풉니다. 이유를 확인한 뒤 확인 문구를 입력해야 합니다.
        </li>
      </ul>
      {fromFile || (status.killSwitchSource ?? "").includes("unreadable") ? (
        <p className="tr-banner__line tr-warn">정지 파일이 있으면 앱은 풀 수 없습니다. <span className="id">scripts/engine-resume.sh</span>로만 풀 수 있습니다.</p>
      ) : null}
      {confirming && !fromFile ? (
        <form
          id={confirmId}
          className="tr-confirm"
          onSubmit={(e: FormEvent) => {
            e.preventDefault();
            if (typed.trim() === "재개") void send("RESUME", true);
          }}
        >
          <label htmlFor={`${confirmId}-input`}>정지를 풀려면 <b>재개</b>라고 입력하세요.</label>
          <input id={`${confirmId}-input`} className="field" value={typed} onChange={(e) => setTyped(e.target.value)} autoComplete="off" autoFocus />
          <button type="submit" className="btn btn--primary" disabled={busy || typed.trim() !== "재개"} aria-busy={busy || undefined}>
            정지 풀기
          </button>
          <button type="button" className="btn" onClick={() => { setConfirming(false); setTyped(""); }}>
            취소
          </button>
        </form>
      ) : null}
      <p className="tr-live" role="status" aria-live="polite">
        {/* 정지 파일이나 엔진이 단계를 바꾸면 지난 요청의 안내는 거짓이 되므로 보이지 않는다. */}
        {message?.level === level ? message.text : ""}
      </p>
      {error ? (
        <p className="error-box" role="alert">
          {error}
        </p>
      ) : null}
    </Panel>
  );
}

// ---------- 3. 한도 ----------

function Bar({ label, ratio, value, tone }: { label: string; ratio: number; value: string; tone?: "warn" }) {
  return (
    <div className="tr-bar">
      <div className="tr-bar__head">
        <span>{label}</span>
        <span className="num">{value}</span>
      </div>
      <div className="meter" role="img" aria-label={`${label} ${Math.round(ratio * 100)}% 사용`}>
        <i style={{ width: cssPercent(ratio), background: tone === "warn" || ratio >= 0.9 ? "var(--warn)" : undefined }} />
      </div>
    </div>
  );
}

function LimitsPanel({ limits }: { limits: ApiState<TradingLimits> }) {
  const d = limits.data;
  return (
    <Panel title="오늘 한도 사용" meta={d?.date}>
      {limits.error ? <ErrorBox message={limits.error} onRetry={limits.reload} /> : null}
      {!d ? (
        limits.loading ? <Skeleton height={140} /> : null
      ) : (
        <div className="tr-bars">
          <Bar label="오늘 주문" ratio={usageRatio(d.ordersToday, d.maxOrdersPerDay)} value={`${d.ordersToday} / ${d.maxOrdersPerDay}건`} />
          <Bar label="오늘 손실" ratio={lossUsage(d)} value={`${formatKrw(Math.max(0, -d.realizedPnlKrw))} / 한도 ${formatKrw(Math.abs(d.dailyLossKrw))}`} />
          <Bar label="보유 종목" ratio={usageRatio(d.holdings, d.maxHoldings)} value={`${d.holdings} / ${d.maxHoldings}종목`} />
          <p className="source-note">종목당 최대 {formatKrw(d.perSymbolMaxKrw)}</p>
          <p className={d.buysHalted ? "tr-warn tr-flagline" : "muted tr-flagline"}>{d.buysHalted ? "한도에 닿아 오늘 신규 매수를 멈췄습니다." : "신규 매수 가능 (한도 미도달)"}</p>
        </div>
      )}
    </Panel>
  );
}

// ---------- 3-1. 후보 선정 ----------

/** 엔진이 스스로 고른 진입 후보와 마지막 순환의 결과. 숫자만 보이고 비밀값은 없다. */
function SelectionPanel({ status }: { status: TradingStatus }) {
  const now = useNow();
  const s = status.selection;
  if (!s) {
    return (
      <Panel title="종목 선정">
        <p className="muted tr-flagline">엔진이 아직 순환을 남기지 않았습니다. 순환이 돌면 후보 선정 결과가 여기 나옵니다.</p>
      </Panel>
    );
  }
  if (s.notEvaluated) {
    return (
      <Panel title="종목 선정" meta={formatShortDateTime(s.at)}>
        <p className="tr-sel__rule">{selectionRuleText(s.scope, s.maxCandidates)}</p>
        <p className="tr-warn tr-flagline">이번 순환에서는 후보를 평가하지 않았습니다: {s.notEvaluated}. 아래 숫자는 지난 순환의 것이 아닙니다.</p>
      </Panel>
    );
  }
  const { top, restCount } = topRejections(s.rejections, 3);
  const members = s.scope === "INDEX_MEMBERS";
  return (
    <Panel title="종목 선정" meta={members ? "지수 구성 종목" : "관심 종목"}>
      <details className="tr-sel__details">
        <summary>선정 규칙 보기</summary>
        <p className="tr-sel__rule">{selectionRuleText(s.scope, s.maxCandidates)}</p>
      </details>
      {members ? (
        <ul className="tr-sel__markets" aria-label="지수 구성 종목 최신성">
          {s.markets.map((m) => (
            <li key={m.market} className={m.usable ? undefined : "tr-warn"}>
              <span className="tr-sel__market">{m.market === "KR" ? "코스피200" : "S&P500·나스닥100"}</span>
              {m.usable ? (
                <span className="num muted">
                  {m.memberCount}종목 · {m.refreshedAt ? formatRelativeTime(m.refreshedAt, now) : "시각 모름"} 갱신
                  {m.reason ? <span className="tr-warn"> · {m.reason}</span> : null}
                </span>
              ) : (
                <span>신규 진입 꺼짐 · {m.reason ?? "구성 종목을 쓸 수 없음"}</span>
              )}
            </li>
          ))}
        </ul>
      ) : null}
      <h4 className="tr-sel__sub">{members ? "판정 경로 기준 숫자" : "이번 순환 숫자"}</h4>
      <dl className="tr-sel__counts">
        <div>
          <dt>진입 조건 판정</dt>
          <dd className="num">{s.qualified}종목</dd>
        </div>
        {members ? (
          <div>
            <dt>구성 종목 통과</dt>
            <dd className="num">{s.passedMembership}종목</dd>
          </div>
        ) : null}
        <div>
          <dt>후보</dt>
          <dd className="num">
            {s.candidates.length}
            {members ? ` / 최대 ${s.maxCandidates}` : ""}
          </dd>
        </div>
        <div>
          <dt>진입</dt>
          <dd className="num">{s.entered}종목</dd>
        </div>
        <div>
          <dt>못 들어감</dt>
          <dd className="num">{s.rejected}종목</dd>
        </div>
      </dl>
      <RejectionList top={top} restCount={restCount} lead="주된 사유" />
      <PathBlocks paths={s.paths} />
      {s.candidates.length > 0 ? (
        <p className="tr-sel__cands">
          <span className="muted">이번 후보</span> <span className="id">{s.candidates.join(" ")}</span>
        </p>
      ) : null}
      <p className="source-note">{formatShortDateTime(s.at)} 순환 기준. 판정은 AI의 판단 재료이고, 주문은 규칙이 정합니다.</p>
    </Panel>
  );
}

/** 탈락 사유를 건수 순으로 한 줄. 건수는 숫자 칸으로 맞춘다. */
function RejectionList({ top, restCount, lead }: { top: [string, number][]; restCount: number; lead?: string }) {
  if (top.length === 0) return null;
  return (
    <p className="tr-sel__why">
      {lead ? <span className="muted">{lead}</span> : null}
      {top.map(([reason, count]) => (
        <span key={reason} className="tr-sel__reason">
          {rejectionLabel(reason)} <span className="num">{count}</span>
        </span>
      ))}
      {restCount > 0 ? <span className="tr-sel__reason muted">그 밖 <span className="num">{restCount}</span></span> : null}
    </p>
  );
}

/** 진입 경로마다 후보, 진입, 탈락 사유. 돌파 경로는 하루 한 번 훑기(시장별) 상태도 보인다. 위의 숫자는 판정 경로의 것이다. */
function PathBlocks({ paths }: { paths: import("../api/types").TradingPath[] }) {
  if (paths.length === 0) return null;
  return (
    <div className="tr-paths" aria-label="진입 경로별 숫자">
      {paths.map((p) => {
        const { top, restCount } = topRejections(p.rejections, 3);
        return (
          <section key={p.id} className={p.enabled ? "tr-path" : "tr-path tr-path--off"}>
            <h4 className="tr-path__title">
              {pathLabel(p.id)} <span className="id">{p.id}</span>
              {p.enabled ? null : <span className="flag"> 꺼짐</span>}
            </h4>
            {p.enabled ? (
              <>
                <p className="tr-path__nums num">
                  후보 {p.candidates} · 진입 {p.entered} · 못 들어감 {p.rejected}
                </p>
                <RejectionList top={top} restCount={restCount} />
                {p.scans.map((c) => {
                  const why = topRejections(c.rejections, 3);
                  return (
                    <p key={c.market} className="tr-path__scan">
                      <span className="tr-sel__market">{c.market === "KR" ? "국내" : "미국"}</span>
                      <span className="num">{c.barDate} 일봉</span> <span className={c.finished ? "muted" : "tr-scan--running"}>{scanProgressText(c)}</span>
                      {why.top.length > 0 ? (
                        <span className="muted">
                          {" "}
                          · {why.top.map(([reason, count]) => `${rejectionLabel(reason)} ${count}`).join(" · ")}
                          {why.restCount > 0 ? ` · 그 밖 ${why.restCount}` : ""}
                        </span>
                      ) : null}
                    </p>
                  );
                })}
              </>
            ) : null}
          </section>
        );
      })}
    </div>
  );
}

// ---------- 4. 보유 종목 ----------

function PositionsPanel({ positions, names }: { positions: ApiState<import("../api/types").TradingPosition[]>; names: (s: string) => string | null }) {
  const rows = positions.data ?? [];
  return (
    <Panel title="모의 보유 종목" meta={`${rows.length}종목`}>
      {positions.error ? <ErrorBox message={positions.error} onRetry={positions.reload} /> : null}
      {rows.length === 0 ? (
        positions.loading ? <Skeleton height={80} /> : <Empty title="모의 보유 종목이 없습니다">진입 규칙이 주문을 내면 여기에 나옵니다.</Empty>
      ) : (
        <div className="table-wrap">
          <table className="table">
            <thead>
              <tr>
                <th scope="col">종목</th>
                <th scope="col">시장</th>
                <th scope="col" className="r">수량</th>
                <th scope="col" className="r">평균 단가</th>
                <th scope="col" className="r">현재가</th>
                <th scope="col" className="r">수익률</th>
                <th scope="col">진입</th>
                <th scope="col" className="r">보호 주문 가격</th>
                <th scope="col">청산 기준</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((p) => (
                <tr key={p.symbol}>
                  <td><SymbolCell symbol={p.symbol} names={names} /></td>
                  <td>{p.market === "KR" ? "국내" : "미국"}</td>
                  <td className="r num">{formatNumber(p.quantity)}</td>
                  <td className="r num">{money(p.avgCost, p.market)}</td>
                  <td className="r num">{p.lastPrice == null ? <span className="muted">시세 없음</span> : money(p.lastPrice, p.market)}</td>
                  <td className={`r num ${changeTone(p.returnPct)}`}>{p.returnPct == null ? "—" : `${p.returnPct > 0 ? "+" : ""}${p.returnPct.toFixed(2)}%`}</td>
                  <td>
                    <span className="num">{formatShortDateTime(p.openedAt)}</span>
                    <span className="tr-pos__rule id">{p.entryRuleId}</span>
                  </td>
                  <td className="r num">{p.protectiveOrderPrice == null ? <span className="flag">보호 주문 없음</span> : money(p.protectiveOrderPrice, p.market)}</td>
                  <td><ExitBasis p={p} /></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </Panel>
  );
}

/** 보유 종목의 청산 기준. 정책 이름 아래에 손절·목표 가격과 현재가까지의 거리를 사실로만 보인다. */
function ExitBasis({ p }: { p: import("../api/types").TradingPosition }) {
  const row = (label: string, price: number | null, fallback: string) => {
    const gap = levelGapPct(price, p.lastPrice);
    return (
      <div className="tr-exit__row">
        <dt>{label}</dt>
        <dd className="num">
          {price == null ? <span className="muted">{fallback}</span> : money(price, p.market)}
          {gap == null ? null : <span className="tr-exit__gap muted">{formatGapPct(gap)}</span>}
        </dd>
      </div>
    );
  };
  return (
    <div className="tr-exit">
      <span className={p.trailing ? "tr-exit__policy tr-exit__policy--trail" : "tr-exit__policy"}>{exitPolicyLabel(p)}</span>
      <dl className="tr-exit__levels">
        {row("손절", p.stopPrice, "고정 -5%")}
        {row("목표", p.targetPrice, "고정 +10%")}
        {p.exitPolicy === "LEVEL" && p.highestClose != null ? (
          <div className="tr-exit__row">
            <dt>최고 종가</dt>
            <dd className="num">{money(p.highestClose, p.market)}</dd>
          </div>
        ) : null}
        {p.maxHoldingTradingDays != null ? (
          <div className="tr-exit__row">
            <dt>최대 보유</dt>
            <dd className="num">{p.maxHoldingTradingDays}거래일</dd>
          </div>
        ) : null}
      </dl>
    </div>
  );
}

// ---------- 5. 주문 ----------

function OrdersPanel({ orders, names }: { orders: ApiState<TradingOrder[]>; names: (s: string) => string | null }) {
  const rows = orders.data ?? [];
  const [open, setOpen] = useState<string | null>(null);
  return (
    <Panel title="최근 주문" meta={`${rows.length}건 · 모의`}>
      {orders.error ? <ErrorBox message={orders.error} onRetry={orders.reload} /> : null}
      {rows.length === 0 ? (
        orders.loading ? <Skeleton height={80} /> : <Empty title="주문 기록이 없습니다">엔진이 규칙에 따라 주문을 내면 이유와 입력값이 함께 남습니다.</Empty>
      ) : (
        <div className="table-wrap">
          <table className="table tr-orders">
            <thead>
              <tr>
                <th scope="col"><span className="sr-only">펼치기</span></th>
                <th scope="col">시각</th>
                <th scope="col">종목</th>
                <th scope="col">구분</th>
                <th scope="col">종류</th>
                <th scope="col" className="r">수량</th>
                <th scope="col" className="r">지정가</th>
                <th scope="col">상태</th>
                <th scope="col">규칙</th>
                <th scope="col">이유</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((o) => {
                const expanded = open === o.id;
                const detailId = `order-${o.id}`;
                return (
                  <Fragment key={o.id}>
                    <tr className={expanded ? "is-open" : undefined}>
                      <td>
                        <button type="button" className="tr-toggle" aria-expanded={expanded} aria-controls={detailId} aria-label={`${o.symbol} 주문 상세 ${expanded ? "접기" : "펼치기"}`} onClick={() => setOpen(expanded ? null : o.id)}>
                          <Chevron open={expanded} />
                        </button>
                      </td>
                      <td className="num" style={{ whiteSpace: "nowrap" }}>{formatShortDateTime(o.createdAt)}</td>
                      <td><SymbolCell symbol={o.symbol} names={names} /></td>
                      <td className={o.side === "BUY" ? "up" : "down"}>{sideLabel(o.side)}</td>
                      <td>{orderKindLabel(o.kind)}</td>
                      <td className="r num">{formatNumber(o.quantity)}</td>
                      <td className="r num">{money(o.limitPrice, o.market)}</td>
                      <td>
                        <span className={o.status === "REJECTED" || o.status === "UNKNOWN" ? "flag" : undefined}>{orderStatusLabel(o.status)}</span>
                      </td>
                      <td className="id">{o.ruleId}</td>
                      <td className="tr-reason">{o.reason ?? <span className="muted">—</span>}</td>
                    </tr>
                    {expanded ? (
                      <tr id={detailId} className="tr-detail">
                        <td />
                        <td colSpan={9}>
                          <OrderDetail order={o} />
                        </td>
                      </tr>
                    ) : null}
                  </Fragment>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
      <p className="source-note news-foot">모의 체결가는 실제보다 낙관적입니다. 펼치면 주문을 낸 규칙의 입력값과 그때의 한도를 볼 수 있습니다.</p>
    </Panel>
  );
}

function OrderDetail({ order: o }: { order: TradingOrder }) {
  const inputs = Object.entries(o.inputValues);
  return (
    <div className="tr-detail__grid">
      <section aria-label="체결">
        <h3>사실 · 체결</h3>
        <p className="num">
          체결가 {o.fillPrice == null ? "아직 없음" : money(o.fillPrice, o.market)}
          {o.optimisticFill ? <span className="tr-tag tr-tag--warn" title="모의 체결이라 실제 호가보다 유리하게 잡혔을 수 있습니다">낙관적 체결</span> : null}
        </p>
        <p className="muted">주문 ID <span className="id">{o.id}</span> · 모드 {o.mode}</p>
      </section>
      <section aria-label="규칙 입력값">
        <h3>규칙 입력값</h3>
        {inputs.length === 0 ? (
          <p className="muted">기록된 입력값이 없습니다.</p>
        ) : (
          <dl className="tr-kv">
            {inputs.map(([k, v]) => (
              <div key={k}>
                <dt className="id">{k}</dt>
                <dd className="num">{v}</dd>
              </div>
            ))}
          </dl>
        )}
      </section>
      <section aria-label="AI 판정" className="tr-ai">
        <h3>AI 판정 (판단 재료)</h3>
        {o.judgmentIds.length === 0 ? (
          <p className="muted">이 주문은 AI 판정을 쓰지 않았습니다.</p>
        ) : (
          <>
            <p className="muted">규칙이 입력으로 읽은 판정입니다. 주문은 규칙이 정했고 AI가 정하지 않았습니다.</p>
            <ul className="tr-ids">
              {o.judgmentIds.map((id) => (
                <li key={id} className="id">
                  {id}
                </li>
              ))}
            </ul>
          </>
        )}
      </section>
      <section aria-label="주문 시점 한도">
        <h3>그때의 한도</h3>
        <p className="num">
          주문 {o.limits.ordersToday}/{o.limits.maxOrdersPerDay}건 · 보유 {o.limits.holdings}/{o.limits.maxHoldings}종목 · 오늘 손익 {formatKrw(o.limits.realizedPnlKrw, true)}
          {o.limits.buysHalted ? " · 신규 매수 멈춤" : ""}
        </p>
      </section>
    </div>
  );
}

// ---------- 6. 청산한 거래 ----------

function ClosedPanel({ closed, names }: { closed: ApiState<import("../api/types").ClosedTrade[]>; names: (s: string) => string | null }) {
  return (
    <Panel title="청산한 거래" meta={`${closed.data?.length ?? 0}건 · 비용을 뺀 순손익`}>
      {closed.error ? <ErrorBox message={closed.error} onRetry={closed.reload} /> : null}
      <TradeTable trades={closed.data ?? []} names={names} loading={closed.loading} empty="아직 청산한 거래가 없습니다" />
    </Panel>
  );
}

function TradeTable({ trades, names, loading, empty }: { trades: import("../api/types").ClosedTrade[]; names: (s: string) => string | null; loading?: boolean; empty: string }) {
  if (trades.length === 0) return loading ? <Skeleton height={60} /> : <Empty title={empty} />;
  return (
    <div className="table-wrap">
      <table className="table">
        <thead>
          <tr>
            <th scope="col">종목</th>
            <th scope="col" className="r">수량</th>
            <th scope="col" className="r">진입가</th>
            <th scope="col" className="r">청산가</th>
            <th scope="col">진입</th>
            <th scope="col">청산</th>
            <th scope="col">진입 규칙</th>
            <th scope="col">청산 규칙</th>
            <th scope="col" className="r">순손익</th>
          </tr>
        </thead>
        <tbody>
          {trades.map((t, i) => (
            <tr key={`${t.symbol}-${t.exitAt}-${i}`}>
              <td><SymbolCell symbol={t.symbol} names={names} /></td>
              <td className="r num">{formatNumber(t.quantity)}</td>
              <td className="r num">{money(t.entryPrice, t.market)}</td>
              <td className="r num">{money(t.exitPrice, t.market)}</td>
              <td className="num">{formatShortDateTime(t.entryAt)}</td>
              <td className="num">{formatShortDateTime(t.exitAt)}</td>
              <td className="id">{t.entryRuleId}</td>
              <td className="id">{t.exitRuleId}</td>
              <td className="r"><PnlText value={t.netPnlKrw} /></td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

// ---------- 7. 실거래 통과 기준 ----------

function GatePanel({ gate }: { gate: ApiState<GoLiveGate> }) {
  const d = gate.data;
  return (
    <Panel title="실거래 통과 기준" meta="ADR-0016">
      {gate.error ? <ErrorBox message={gate.error} onRetry={gate.reload} /> : null}
      {!d ? (
        gate.loading ? <Skeleton height={160} /> : null
      ) : (
        <>
          <p className="tr-gate__all" role="status">
            통과 전에는 실거래를 켤 수 없습니다. <span className="muted">모든 기준 충족: {d.allMet ? "예" : "아니오"}</span>
          </p>
          <ul className="tr-gate">
            {d.criteria.map((c) => {
              const row = describeCriterion(c);
              const ratio = row.ratio;
              return (
                <li key={c.id} className={c.met ? "is-met" : undefined}>
                  <div className="tr-gate__head">
                    <span className="tr-gate__mark" aria-hidden="true">{c.met ? "충족" : "미충족"}</span>
                    <strong>{row.title}</strong>
                    {row.kind === "manual" ? <span className="tr-tag">직접 확인</span> : null}
                    <span className="sr-only">{c.met ? "충족" : "미충족"}</span>
                    {row.kind === "insufficient" ? <span className="tr-gate__val muted">데이터 부족</span> : null}
                    {row.valueText ? <span className="num tr-gate__val">{row.valueText}</span> : null}
                  </div>
                  {ratio != null ? (
                    <div className="meter" role="img" aria-label={`${row.title} ${Math.round(ratio * 100)}%`}>
                      <i style={{ width: cssPercent(ratio) }} />
                    </div>
                  ) : null}
                  <p className="muted">{c.note}</p>
                </li>
              );
            })}
          </ul>
          <p className="source-note">기준을 모두 채워도 실거래는 자동으로 켜지지 않습니다. 사람이 직접 켭니다.</p>
        </>
      )}
    </Panel>
  );
}

// ---------- 8. 백테스트 ----------

function EquityCurve({ points }: { points: { at: string; pnlKrw: number }[] }) {
  const W = 600;
  const H = 140;
  const path = equityPath(points.map((p) => p.pnlKrw), W, H);
  if (!path) return <p className="muted">곡선을 그리기에 점이 부족합니다.</p>;
  const last = points[points.length - 1]!;
  return (
    <figure className="tr-curve">
      <svg viewBox={`0 0 ${W} ${H}`} preserveAspectRatio="none" role="img" aria-label={`누적 순손익 곡선, 마지막 ${formatKrw(last.pnlKrw, true)}`}>
        <line x1="0" x2={W} y1={path.zeroY} y2={path.zeroY} className="tr-curve__zero" />
        <path d={path.d} className={`tr-curve__line tr-curve__line--${changeTone(last.pnlKrw)}`} />
      </svg>
      <figcaption className="muted num">
        {formatShortDateTime(points[0]!.at)} ~ {formatShortDateTime(last.at)} · 점선은 0원
      </figcaption>
    </figure>
  );
}

function RuleTable({ title, rows }: { title: string; rows: BacktestSummary["byEntryRule"] }) {
  return (
    <table className="table">
      <caption className="tr-caption">{title}</caption>
      <thead>
        <tr>
          <th scope="col">규칙</th>
          <th scope="col" className="r">거래</th>
          <th scope="col" className="r">승</th>
          <th scope="col" className="r">순손익</th>
        </tr>
      </thead>
      <tbody>
        {rows.length === 0 ? (
          <tr><td colSpan={4} className="muted">없음</td></tr>
        ) : (
          rows.map((r) => (
            <tr key={r.ruleId}>
              <td className="id">{r.ruleId}</td>
              <td className="r num">{r.trades}</td>
              <td className="r num">{r.wins}</td>
              <td className="r"><PnlText value={r.netPnlKrw} /></td>
            </tr>
          ))
        )}
      </tbody>
    </table>
  );
}

const BACKTEST_ENTRY_PATHS = [
  { id: "entry.judgment_sma", label: "판정 경로 (가격만 쓰면 종가 > 이동평균)" },
  { id: "entry.breakout", label: "돌파 매수" },
];

function backtestPathsText(ids: string[] | undefined): string {
  if (!ids || ids.length === 0) return "기록 없음";
  return ids.map((id) => BACKTEST_ENTRY_PATHS.find((p) => p.id === id)?.label.split(" (")[0] ?? id).join(" + ");
}

function backtestExitText(policy: "FIXED" | "LEVEL" | null | undefined, byPath?: Record<string, "FIXED" | "LEVEL">): string {
  if (policy === "FIXED") return "고정 손절·익절";
  if (policy === "LEVEL") return "지지선 손절·저항선 목표";
  // 경로마다 다르면(규칙대로) 경로별로 적는다.
  const entries = Object.entries(byPath ?? {});
  if (entries.length > 0) {
    return entries.map(([id, p]) => `${backtestPathsText([id])}: ${p === "LEVEL" ? "지지선" : "고정"}`).join(" · ");
  }
  return "기록 없음";
}

function BacktestPanel({ latest, names, sample }: { latest: ApiState<BacktestSummary | null>; names: (s: string) => string | null; sample: boolean }) {
  const initial = defaultBacktestRange(new Date());
  const [from, setFrom] = useState(initial.from);
  const [to, setTo] = useState(initial.to);
  const [priceOnly, setPriceOnly] = useState(true);
  // 경로를 하나도 고르지 않거나 매도 방식을 "규칙대로"로 두면 규칙 파일대로 돌린다(요청에 싣지 않는다).
  const [paths, setPaths] = useState<string[]>([]);
  const [exitPolicy, setExitPolicy] = useState<"" | "FIXED" | "LEVEL">("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [fresh, setFresh] = useState<BacktestSummary | null>(null);
  const result = fresh ?? latest.data;
  const invalid = !from || !to || from > to;

  async function run(e: FormEvent) {
    e.preventDefault();
    if (invalid || busy) return;
    setBusy(true);
    setError(null);
    try {
      setFresh(await api.runBacktest(from, to, priceOnly, paths.length > 0 ? paths : undefined, exitPolicy || undefined));
      latest.reload();
    } catch (err) {
      if (err instanceof ApiUnreachable) setError("서버에 연결하지 못했습니다.");
      else if (err instanceof ApiError) {
        const lead = err.status === 409 ? "이미 돌고 있는 백테스트가 있습니다. 끝나면 다시 실행하세요. " : err.status === 503 ? "지금은 돌릴 수 없습니다. " : err.status === 400 ? "요청을 확인하세요. " : "";
        setError(`${lead}${err.message}`);
      } else setError("실패했습니다");
    } finally {
      setBusy(false);
    }
  }

  return (
    <Panel title="백테스트" meta={result ? `${formatShortDateTime(result.ranAt)} 실행` : undefined}>
      <form className="tr-bt-form" onSubmit={run}>
        <label>
          <span>시작일</span>
          <input type="date" className="field" value={from} max={to || undefined} onChange={(e) => setFrom(e.target.value)} required />
        </label>
        <label>
          <span>종료일</span>
          <input type="date" className="field" value={to} min={from || undefined} onChange={(e) => setTo(e.target.value)} required />
        </label>
        <label className="tr-check">
          <input type="checkbox" checked={priceOnly} onChange={(e) => setPriceOnly(e.target.checked)} />
          가격만 쓰기 (priceOnly)
        </label>
        <div className="tr-bt-group" role="group" aria-label="진입 경로">
          <span>진입 경로 (고르지 않으면 규칙대로)</span>
          <div className="tr-bt-paths">
            {BACKTEST_ENTRY_PATHS.map((p) => (
              <label key={p.id} className="tr-check">
                <input
                  type="checkbox"
                  checked={paths.includes(p.id)}
                  onChange={(e) => setPaths((cur) => (e.target.checked ? [...cur, p.id] : cur.filter((x) => x !== p.id)))}
                />
                {p.label}
              </label>
            ))}
          </div>
        </div>
        <label>
          <span>매도 방식</span>
          <select className="field" value={exitPolicy} onChange={(e) => setExitPolicy(e.target.value as "" | "FIXED" | "LEVEL")}>
            <option value="">규칙대로 (경로마다)</option>
            <option value="FIXED">고정 손절·익절</option>
            <option value="LEVEL">지지선 손절·저항선 목표</option>
          </select>
        </label>
        <button type="submit" className="btn btn--primary" disabled={busy || invalid || sample} aria-busy={busy || undefined}>
          {busy ? "돌리는 중…" : "백테스트 실행"}
        </button>
      </form>
      <p className="source-note">
        판정에 기댄 규칙은 운영을 시작한 뒤 저장된 판정으로만 백테스트할 수 있습니다. 과거 구간 전체를 돌리려면 가격만 쓰기를 켜 두세요. 실제 주문은 나가지 않습니다.
        매도 방식을 고르면 이 실행의 모든 진입 경로에 같게 적용하고, 고르지 않으면 규칙 파일의 경로별 방식(판정 경로 고정, 돌파 경로 지지선)대로 돕니다.
        가격만 쓰면 지수 구성 종목을 시장마다 최대 100개(합계 200개) 돌리므로 몇 분 걸릴 수 있습니다(최대 5분).
      </p>
      <div role="status" aria-live="polite">
        {busy ? <p className="muted">일봉을 받아 돌리는 중입니다. 몇 분 걸릴 수 있습니다. 이 창을 닫지 말고 기다리세요(한 번에 하나만 돕니다).</p> : null}
      </div>
      {error ? <p className="error-box" role="alert">{error}</p> : null}
      {latest.error ? <ErrorBox message={latest.error} onRetry={latest.reload} /> : null}

      {!result ? (
        latest.loading ? <Skeleton height={120} /> : <Empty title="아직 돌린 백테스트가 없습니다">기간을 정하고 실행하면 결과가 여기에 남습니다.</Empty>
      ) : (
        <div className="tr-bt">
          <dl className="tr-stats">
            <div><dt>기간</dt><dd className="num">{result.from ?? "?"} ~ {result.to ?? "?"}</dd></div>
            <div><dt>거래</dt><dd className="num">{formatNumber(result.tradeCount)}건</dd></div>
            <div><dt>순손익</dt><dd><PnlText value={result.netPnlKrw} /></dd></div>
            <div><dt>최대 낙폭</dt><dd className="num down">{formatKrw(result.maxDrawdownKrw)}</dd></div>
            <div><dt>승률</dt><dd className="num">{formatRatio(result.winRate)}</dd></div>
            <div><dt>규칙 버전</dt><dd className="id">{result.ruleSetVersion}</dd></div>
            <div><dt>진입 경로</dt><dd>{backtestPathsText(result.entryPaths)}</dd></div>
            <div><dt>매도 방식</dt><dd>{backtestExitText(result.exitPolicy, result.exitByPath)}</dd></div>
          </dl>
          <p className="tr-banner__line tr-warn">
            {result.priceOnly ? "가격만 쓴 백테스트: 판정 조건 없이 돌렸으므로 판정에 기댄 규칙의 성적이 아닙니다. " : ""}
            {result.optimistic ? "모의 체결은 실제보다 낙관적입니다. " : ""}
            {result.note}
          </p>
          <EquityCurve points={result.equityCurve} />
          <div className="grid-2">
            <RuleTable title="진입 규칙별" rows={result.byEntryRule} />
            <RuleTable title="청산 규칙별" rows={result.byExitRule} />
          </div>
          {Object.keys(result.refusals).length > 0 ? (
            <p className="muted">
              주문 {formatNumber(result.ordersSubmitted)}건 제출, 거절 사유:{" "}
              {Object.entries(result.refusals).map(([k, v]) => `${k} ${v}건`).join(", ")}
            </p>
          ) : null}
          <h3 className="tr-sub">거래 목록</h3>
          <TradeTable trades={result.trades} names={names} empty="이 기간에는 거래가 없었습니다" />
        </div>
      )}
    </Panel>
  );
}

function Chevron({ open }: { open: boolean }) {
  return (
    <svg viewBox="0 0 16 16" width="12" height="12" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" style={{ transform: open ? "rotate(90deg)" : undefined, transition: "transform 150ms var(--ease-out)" }}>
      <path d="M6 3.5 10.5 8 6 12.5" />
    </svg>
  );
}
