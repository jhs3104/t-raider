import { Fragment, useEffect, useState, type FormEvent, type ReactNode } from "react";
import { ApiError, ApiUnreachable, api } from "../api/client";
import type { RollingBacktestRequest, RollingBacktestRun, RollingRun, SignalKindScore, SignalScoreRun } from "../api/types";
import { formatNumber, formatShortDateTime } from "../lib/format";
import {
  axisTicks,
  formatElapsed,
  formatKrwShort,
  niceCeil,
  formatPct,
  intervalDomain,
  intervalTone,
  measurementReasonLabel,
  pairSignalKinds,
  positionPct,
  rollingCriteria,
  signalCriteria,
  signalKindLabel,
  windowBars,
  type CriterionCheck,
  type IntervalDomain,
} from "../lib/measurement";
import { formatKrw } from "../lib/trading";
import type { ApiState } from "../lib/useApi";
import { Empty, ErrorBox, Panel, Skeleton } from "./ui";

type Running = "scores" | "rolling" | null;

/**
 * 차트 신호 측정(ADR-0033, 설계 8절의 백테스트 화면). 시세 일봉만으로 계산한 사실이고 AI 판단이 아니다.
 * 측정과 백테스트는 서버에서 한 번에 하나만 돌므로 한쪽이 도는 동안 다른 쪽 단추도 막는다.
 */
export function ChartSignalMeasurement({ scores, rolling }: { scores: ApiState<SignalScoreRun | null>; rolling: ApiState<RollingBacktestRun | null> }) {
  const [running, setRunning] = useState<Running>(null);
  return (
    <>
      <SignalScorePanel latest={scores} running={running} setRunning={setRunning} />
      <RollingPanel latest={rolling} running={running} setRunning={setRunning} />
    </>
  );
}

function FactTag() {
  return <span className="ms-fact">가격만 쓴 측정 · AI 판단 아님</span>;
}

function runErrorText(err: unknown): string {
  if (err instanceof ApiUnreachable) return "서버에 연결하지 못했습니다.";
  if (err instanceof ApiError) {
    const lead = err.status === 409 ? "다른 측정이나 백테스트가 돌고 있습니다. 끝나면 다시 실행하세요. " : err.status === 400 ? "요청을 확인하세요. " : "";
    return `${lead}${err.message}`;
  }
  return "실패했습니다";
}

/** 오래 도는 요청 하나의 진행·실패·결과. 시작한 뒤 지난 초를 센다. */
function useLongRun<T>(me: Exclude<Running, null>, running: Running, setRunning: (r: Running) => void) {
  const [startedAt, setStartedAt] = useState<number | null>(null);
  const [elapsed, setElapsed] = useState(0);
  const [error, setError] = useState<string | null>(null);
  const [fresh, setFresh] = useState<T | null>(null);
  useEffect(() => {
    if (startedAt == null) return;
    const id = window.setInterval(() => setElapsed(Math.floor((Date.now() - startedAt) / 1000)), 1000);
    return () => window.clearInterval(id);
  }, [startedAt]);
  async function start(fn: () => Promise<T>, onDone: () => void) {
    if (running) return;
    setRunning(me);
    setStartedAt(Date.now());
    setElapsed(0);
    setError(null);
    try {
      setFresh(await fn());
      onDone();
    } catch (err) {
      setError(runErrorText(err));
    } finally {
      setStartedAt(null);
      setRunning(null);
    }
  }
  return { busy: running === me, blocked: running != null && running !== me, elapsed, error, fresh, start };
}

function RunStatus({ busy, blocked, elapsed, expect }: { busy: boolean; blocked: boolean; elapsed: number; expect: string }) {
  return (
    <div role="status" aria-live="polite" className="ms-status">
      {busy ? (
        <p>
          <span className="ms-status__pulse" aria-hidden="true" />
          돌리는 중 <span className="num">{formatElapsed(elapsed)}</span> · {expect} 창을 닫아도 서버에서 계속 돌고, 끝나면 최근 결과로 보입니다.
        </p>
      ) : blocked ? (
        <p className="muted">다른 측정이 끝나야 실행할 수 있습니다.</p>
      ) : null}
    </div>
  );
}

function IndexFacts({ bars, errors }: { bars: Record<string, number>; errors: Record<string, string> }) {
  const markets = Object.entries(bars);
  return (
    <>
      {markets.length === 0 ? "받지 않음" : markets.map(([m, n]) => `${m} ${formatNumber(n)}개`).join(" · ")}
      {Object.keys(errors).length > 0 ? <span className="tr-tag tr-tag--warn">받기 실패</span> : null}
    </>
  );
}

function IndexErrorLine({ errors }: { errors: Record<string, string> }) {
  const entries = Object.entries(errors);
  if (entries.length === 0) return null;
  return (
    <p className="tr-banner__line tr-warn" role="alert">
      지수 일봉을 받지 못한 시장: {entries.map(([m, e]) => `${m} (${e})`).join(", ")}. 그 시장은 관문을 켠 쪽에서 신호를 모두 막으므로 관문 켬의 숫자를 그대로 읽지 마세요.
    </p>
  );
}

function Check() {
  return (
    <svg className="ms-check" viewBox="0 0 12 12" width="12" height="12" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M2.5 6.3 5 8.6 9.5 3.6" />
    </svg>
  );
}

/** 충족은 채운 칩과 체크, 미달은 흐린 글자만. 미달이 흔한 측정이라 미달을 꾸미면 충족이 묻힌다. */
function Mark({ met, verdict = false }: { met: boolean; verdict?: boolean }) {
  const text = verdict ? (met ? "통과" : "통과 못함") : met ? "충족" : "미달";
  return (
    <span className={`ms-mark ${met ? "ms-mark--ok" : "ms-mark--fail"}${verdict ? " ms-mark--verdict" : ""}`}>
      {met ? <Check /> : null}
      {text}
    </span>
  );
}

function RunBlock({ children, hint }: { children: ReactNode; hint: string }) {
  return (
    <div className="ms-form__run">
      {children}
      <span className="ms-form-hint">{hint}</span>
    </div>
  );
}

function PeriodGroup({ from, to, setFrom, setTo }: { from: string; to: string; setFrom: (v: string) => void; setTo: (v: string) => void }) {
  return (
    <fieldset className="ms-form__group">
      <legend>기간 <span className="muted">(비우면 오늘까지 2년)</span></legend>
      <div className="ms-form__row">
        <label>
          <span>시작일</span>
          <input type="date" className="field" value={from} max={to || undefined} onChange={(e) => setFrom(e.target.value)} />
        </label>
        <label>
          <span>종료일</span>
          <input type="date" className="field" value={to} min={from || undefined} onChange={(e) => setTo(e.target.value)} />
        </label>
      </div>
    </fieldset>
  );
}

// ---------- 신호 채점 ----------

function SignalScorePanel({ latest, running, setRunning }: { latest: ApiState<SignalScoreRun | null>; running: Running; setRunning: (r: Running) => void }) {
  const [from, setFrom] = useState("");
  const [to, setTo] = useState("");
  const job = useLongRun<SignalScoreRun>("scores", running, setRunning);
  const result = job.fresh ?? latest.data;
  const invalid = from !== "" && to !== "" && from > to;

  function submit(e: FormEvent) {
    e.preventDefault();
    if (invalid) return;
    void job.start(() => api.runSignalScores(from || undefined, to || undefined), latest.reload);
  }

  return (
    <Panel title="차트 신호 채점" meta={result ? `${formatShortDateTime(result.ranAt)} 실행` : undefined} aside={<FactTag />}>
      <form className="ms-form" onSubmit={submit}>
        <PeriodGroup from={from} to={to} setFrom={setFrom} setTo={setTo} />
        <RunBlock hint="200종목 일봉을 받아 3~4분 걸립니다.">
          <button type="submit" className="btn btn--primary" disabled={job.busy || job.blocked || invalid || latest.sample} aria-busy={job.busy || undefined}>
            {job.busy ? "채점하는 중…" : "신호 채점 실행"}
          </button>
        </RunBlock>
      </form>
      <RunStatus busy={job.busy} blocked={job.blocked} elapsed={job.elapsed} expect="보통 3~4분 걸립니다." />
      {job.error ? <p className="error-box" role="alert">{job.error}</p> : null}
      {latest.error ? <ErrorBox message={latest.error} onRetry={latest.reload} /> : null}

      {!result ? (
        latest.loading ? <Skeleton height={220} /> : <Empty title="아직 채점한 적이 없습니다">실행하면 신호 종류마다 시장 추세 관문을 끈 것과 켠 것을 나란히 채점합니다.</Empty>
      ) : (
        <SignalScoreResult result={result} />
      )}
    </Panel>
  );
}

function SignalScoreResult({ result }: { result: SignalScoreRun }) {
  const pairs = pairSignalKinds(result.kinds);
  const passed = result.kinds.filter((k) => k.passed).length;
  const domain = intervalDomain(result.kinds.flatMap((k) => [k.ci95LowerPct, k.ci95UpperPct, k.meanExcessOverMembersPct]));
  return (
    <div className="tr-bt">
      <p className={`ms-verdict${passed > 0 ? " ms-verdict--pass" : ""}`}>
        <strong>{passed > 0 ? `통과한 신호 ${passed}개` : "통과한 신호 없음"}</strong>
        <span className="muted num">
          {" "}
          · {result.kinds.length}개 채점 중 {passed}개 · 기준 넷을 모두 채워야 통과 (ADR-0033)
        </span>
      </p>
      <dl className="tr-stats ms-stats">
        <div><dt>기간</dt><dd className="num ms-nowrap">{result.from} ~ {result.to}</dd></div>
        <div><dt>규칙 버전</dt><dd className="id">{result.ruleSetVersion}</dd></div>
        <div><dt>대상</dt><dd className="num">지수 구성 {formatNumber(result.targets)}종목</dd></div>
        <div><dt>지수 일봉 (관문용)</dt><dd className="num"><IndexFacts bars={result.indexBars} errors={result.indexErrors} /></dd></div>
      </dl>
      <IndexErrorLine errors={result.indexErrors} />

      <IntervalChart pairs={pairs} domain={domain} />
      <CriteriaTable pairs={pairs} />
      <FlowDetails pairs={pairs} />

      <p className="source-note ms-note">
        초과수익은 신호마다 비용을 뺀 수익률에서 같은 기간 같은 시장 채점 대상 종목을 똑같이 나눠 든 수익률을 뺀 값이고, 평균과 신뢰구간은 날짜별 평균으로 냅니다.
      </p>
    </div>
  );
}

const gateLabel = (on: boolean) => (on ? "관문 켬" : "관문 끔");

function IntervalChart({ pairs, domain }: { pairs: ReturnType<typeof pairSignalKinds>; domain: IntervalDomain }) {
  const ticks = axisTicks(domain);
  const zero = positionPct(0, domain);
  return (
    <figure className="ms-ci" aria-label="신호별 평균 초과수익과 95% 신뢰구간">
      <div className="ms-ci__grid">
        {pairs.map((p) => {
          const rows = [p.off, p.on].filter((k): k is SignalKindScore => k != null);
          return rows.map((k, i) => (
            <Fragment key={`${p.kind}-${k.marketTrendGate}`}>
              {i === 0 ? (
                <div className="ms-ci__kind" style={{ gridRow: `span ${rows.length}` }}>
                  <strong>{signalKindLabel(p.kind)}</strong>
                  <span className="id">{p.ruleId}</span>
                </div>
              ) : null}
              <div className={`ms-ci__gate${i === 0 ? " is-first" : ""}`}>{gateLabel(k.marketTrendGate)}</div>
              <IntervalTrack k={k} domain={domain} ticks={ticks} zero={zero} first={i === 0} />
              <div className={`ms-ci__val num${i === 0 ? " is-first" : ""}`}>
                {k.meanExcessOverMembersPct == null ? (
                  <span className="muted">신호 없음</span>
                ) : (
                  <>
                    <b>{formatPct(k.meanExcessOverMembersPct)}</b>
                    <span className="muted">
                      [{formatPct(k.ci95LowerPct)}, {formatPct(k.ci95UpperPct)}]
                    </span>
                  </>
                )}
              </div>
            </Fragment>
          ));
        })}
        <div className="ms-ci__axis-label muted">초과수익</div>
        <div className="ms-ci__axis" aria-hidden="true">
          {ticks.map((t) => (
            <span key={t} className={`ms-ci__tick${t === 0 ? " is-zero" : ""}`} style={{ left: `${positionPct(t, domain)}%` }}>
              {t === 0 ? "0" : formatPct(t, domain.step < 1 ? 2 : 0)}
            </span>
          ))}
        </div>
        <div />
      </div>
      <figcaption className="muted">
        점은 평균 초과수익, 막대는 95% 신뢰구간입니다. 막대가 통째로 0선 오른쪽에 있어야 하한 기준을 넘습니다. 막대 색: <span className="up">빨강</span> 구간 전체가 0 위 ·{" "}
        <span className="down">파랑</span> 전체가 0 아래 · 회색 0을 걸침(우연과 구별되지 않음).
      </figcaption>
    </figure>
  );
}

function IntervalTrack({ k, domain, ticks, zero, first }: { k: SignalKindScore; domain: IntervalDomain; ticks: number[]; zero: number; first: boolean }) {
  const lo = k.ci95LowerPct;
  const hi = k.ci95UpperPct;
  const mean = k.meanExcessOverMembersPct;
  const tone = intervalTone(lo, hi);
  const label =
    mean == null
      ? `${signalKindLabel(k.kind)} ${gateLabel(k.marketTrendGate)}: 신호 없음`
      : `${signalKindLabel(k.kind)} ${gateLabel(k.marketTrendGate)}: 평균 ${formatPct(mean)}, 95% 신뢰구간 ${formatPct(lo)} ~ ${formatPct(hi)}`;
  return (
    <div className={`ms-ci__track${first ? " is-first" : ""}`} role="img" aria-label={label}>
      {ticks.map((t) => (t === 0 ? null : <span key={t} className="ms-ci__gridline" style={{ left: `${positionPct(t, domain)}%` }} />))}
      <span className="ms-ci__zero" style={{ left: `${zero}%` }} />
      {lo != null && hi != null ? (
        <span className={`ms-ci__bar ms-ci__bar--${tone}`} style={{ left: `${positionPct(lo, domain)}%`, width: `${positionPct(hi, domain) - positionPct(lo, domain)}%` }} />
      ) : null}
      {mean != null ? <span className={`ms-ci__mean ms-ci__mean--${tone}`} style={{ left: `${positionPct(mean, domain)}%` }} /> : null}
    </div>
  );
}

const isPositive = (v: number | null) => v != null && v > 0;

function CritCell({ c }: { c: CriterionCheck }) {
  return (
    <td className={`r num ${c.met ? "ms-hit" : "ms-miss"}`}>
      {c.met ? <Check /> : null}
      {c.value}
      {c.met ? <span className="sr-only"> 충족</span> : <span className="sr-only"> 미달</span>}
    </td>
  );
}

function CriteriaTable({ pairs }: { pairs: ReturnType<typeof pairSignalKinds> }) {
  const rows = pairs.flatMap((p) => [p.off, p.on].filter((k): k is SignalKindScore => k != null));
  const min = rows[0]?.minSignals ?? 300;
  return (
    <div className="table-wrap">
      <table className="table ms-table">
        <caption className="tr-caption">기준별 (ADR-0033 5.1, 결과를 보고 바꾸지 않는 기준) · 체크는 충족, 흐린 값은 미달</caption>
        <thead>
          <tr>
            <th scope="col">신호</th>
            <th scope="col">관문</th>
            <th scope="col" className="r">채점<span className="ms-th-rule">{min}건 이상</span></th>
            <th scope="col" className="r">평균 초과수익<span className="ms-th-rule">&gt; 0</span></th>
            <th scope="col" className="r">신뢰구간 하한<span className="ms-th-rule">&gt; 0</span></th>
            <th scope="col" className="r">앞 절반<span className="ms-th-rule">&gt; 0</span></th>
            <th scope="col" className="r">뒤 절반<span className="ms-th-rule">&gt; 0</span></th>
            <th scope="col" className="r">관문에 막힘</th>
            <th scope="col">결과</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((k) => {
            const [samples, mean, ciLower] = signalCriteria(k);
            const blockedTitle = reasonsText(k.trendGateBlocked);
            return (
              <tr key={`${k.kind}-${k.marketTrendGate}`} className={k.marketTrendGate ? "" : "ms-row-first"}>
                <td>{k.marketTrendGate ? null : signalKindLabel(k.kind)}</td>
                <td className="muted">{k.marketTrendGate ? "켬" : "끔"}</td>
                <CritCell c={samples!} />
                <CritCell c={mean!} />
                <CritCell c={ciLower!} />
                <CritCell c={{ id: "first", label: "", met: isPositive(k.firstHalfMeanPct), value: formatPct(k.firstHalfMeanPct) }} />
                <CritCell c={{ id: "second", label: "", met: isPositive(k.secondHalfMeanPct), value: formatPct(k.secondHalfMeanPct) }} />
                <td className="r num">
                  {k.marketTrendGate ? (
                    <>
                      {formatNumber(k.trendGateBlockedTotal)}건
                      {blockedTitle ? <span className="ms-sub">{blockedTitle}</span> : null}
                    </>
                  ) : (
                    <span className="muted">—</span>
                  )}
                </td>
                <td>
                  <Mark met={k.passed} verdict />
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

function reasonsText(m: Record<string, number>): string {
  const e = Object.entries(m);
  if (e.length === 1) return measurementReasonLabel(e[0]![0]);
  return e.map(([r, n]) => `${measurementReasonLabel(r)} ${formatNumber(n)}`).join(", ");
}

function FlowDetails({ pairs }: { pairs: ReturnType<typeof pairSignalKinds> }) {
  const rows = pairs.flatMap((p) => [p.off, p.on].filter((k): k is SignalKindScore => k != null));
  return (
    <details className="tr-sel__details ms-flow">
      <summary>신호가 채점까지 가는 흐름과 읽을 때 조심할 것</summary>
      <div className="table-wrap">
        <table className="table ms-table">
          <thead>
            <tr>
              <th scope="col">신호</th>
              <th scope="col">관문</th>
              <th scope="col" className="r">탐지</th>
              <th scope="col" className="r">앞 거래와 겹침</th>
              <th scope="col">사지 못함</th>
              <th scope="col">관문에 막힘</th>
              <th scope="col" className="r">기간 끝까지 안 끝남</th>
              <th scope="col" className="r">채점 못함</th>
              <th scope="col" className="r">채점</th>
              <th scope="col">청산 규칙별</th>
            </tr>
          </thead>
          <tbody>
            {rows.map((k) => (
              <tr key={`${k.kind}-${k.marketTrendGate}`} className={k.marketTrendGate ? "" : "ms-row-first"}>
                <td>{k.marketTrendGate ? null : signalKindLabel(k.kind)}</td>
                <td className="muted">{k.marketTrendGate ? "켬" : "끔"}</td>
                <td className="r num">{formatNumber(k.detected)}</td>
                <td className="r num">{formatNumber(k.overlapping)}</td>
                <td className="num">
                  {formatNumber(k.notEnteredTotal)} <span className="muted">{reasonsText(k.notEntered)}</span>
                </td>
                <td className="num">
                  {k.marketTrendGate ? (
                    <>
                      {formatNumber(k.trendGateBlockedTotal)} <span className="muted">{reasonsText(k.trendGateBlocked)}</span>
                    </>
                  ) : (
                    <span className="muted">—</span>
                  )}
                </td>
                <td className="r num">{formatNumber(k.unfinished)}</td>
                <td className="r num">{formatNumber(k.unscored)}</td>
                <td className="r num">{formatNumber(k.signals)}</td>
                <td className="num ms-exits">
                  {Object.entries(k.exitRules).map(([id, n]) => (
                    <span key={id}>
                      <span className="id">{id}</span> {formatNumber(n)}
                    </span>
                  ))}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <p className="source-note ms-note">
        다음 날 시가에 사고 시가·종가에서만 판다고 보는 낙관적 체결이고, 구성 종목은 오늘 기준이라 그동안 빠진 종목이 없습니다(생존 편향). 주문은 나가지 않습니다.
      </p>
    </details>
  );
}

// ---------- 시작일을 옮기는 백테스트 ----------

const ROLLING_PATHS = [
  { id: "entry.breakout", label: "돌파" },
  { id: "entry.pullback", label: "눌림목" },
  { id: "entry.rebound", label: "반등" },
  { id: "entry.judgment_sma", label: "판정 경로 (가격만: 종가 > 이동평균)" },
];
const pathText = (id: string) => ROLLING_PATHS.find((p) => p.id === id)?.label.split(" (")[0] ?? id;
const exitText = (p: string) => (p === "LEVEL" ? "지지선 손절·저항선 목표" : p === "FIXED" ? "고정 손절·익절" : p);

function RollingPanel({ latest, running, setRunning }: { latest: ApiState<RollingBacktestRun | null>; running: Running; setRunning: (r: Running) => void }) {
  const [from, setFrom] = useState("");
  const [to, setTo] = useState("");
  const [paths, setPaths] = useState<string[]>(["entry.breakout"]);
  const [exitPolicy, setExitPolicy] = useState<"" | "FIXED" | "LEVEL">("");
  const [gate, setGate] = useState<"" | "off" | "on">("");
  const [chartFilter, setChartFilter] = useState(false);
  const job = useLongRun<RollingBacktestRun>("rolling", running, setRunning);
  const result = job.fresh ?? latest.data;
  const judgmentOn = paths.includes("entry.judgment_sma");
  const invalid = (from !== "" && to !== "" && from > to) || paths.length === 0;

  function submit(e: FormEvent) {
    e.preventDefault();
    if (invalid) return;
    const body: RollingBacktestRequest = {
      from: from || undefined,
      to: to || undefined,
      entryPaths: paths,
      exitPolicy: exitPolicy || undefined,
      chartFilter: judgmentOn ? chartFilter : undefined,
      marketTrendGate: gate === "" ? undefined : gate === "on",
    };
    void job.start(() => api.runRollingBacktest(body), latest.reload);
  }

  return (
    <Panel title="시작일을 옮기는 백테스트" meta={result ? `${formatShortDateTime(result.ranAt)} 실행` : undefined} aside={<FactTag />}>
      <form className="ms-form" onSubmit={submit}>
        <PeriodGroup from={from} to={to} setFrom={setFrom} setTo={setTo} />
        <fieldset className="ms-form__group">
          <legend>진입·매도</legend>
          <div className="ms-form__row">
        <div className="tr-bt-group" role="group" aria-label="진입 경로">
          <span>진입 경로</span>
          <div className="tr-bt-paths">
            {ROLLING_PATHS.map((p) => (
              <label key={p.id} className="tr-check">
                <input type="checkbox" checked={paths.includes(p.id)} onChange={(e) => setPaths((cur) => (e.target.checked ? [...cur, p.id] : cur.filter((x) => x !== p.id)))} />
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
          </div>
        </fieldset>
        <fieldset className="ms-form__group">
          <legend>옵션</legend>
          <div className="ms-form__row">
        <label>
          <span>시장 추세 관문</span>
          <select className="field ms-gate-select" value={gate} onChange={(e) => setGate(e.target.value as "" | "off" | "on")}>
            <option value="">둘 다 (끈 것, 켠 것)</option>
            <option value="off">끈 것만</option>
            <option value="on">켠 것만</option>
          </select>
        </label>
        <label className="tr-check" title={judgmentOn ? undefined : "판정 경로를 골라야 켤 수 있습니다"}>
          <input type="checkbox" checked={judgmentOn && chartFilter} disabled={!judgmentOn} onChange={(e) => setChartFilter(e.target.checked)} />
          차트 거름망 (판정 경로만)
        </label>
          </div>
        </fieldset>
        <RunBlock hint="창 수십 개를 돌려 몇 분 걸립니다. 관문 둘 다면 두 번 돕니다.">
          <button type="submit" className="btn btn--primary" disabled={job.busy || job.blocked || invalid || latest.sample} aria-busy={job.busy || undefined}>
            {job.busy ? "돌리는 중…" : "백테스트 실행"}
          </button>
        </RunBlock>
      </form>
      {paths.length === 0 ? <p className="tr-warn ms-form-hint" role="alert">진입 경로를 하나 이상 고르세요.</p> : null}
      <RunStatus busy={job.busy} blocked={job.blocked} elapsed={job.elapsed} expect="몇 분 걸립니다." />
      {job.error ? <p className="error-box" role="alert">{job.error}</p> : null}
      {latest.error ? <ErrorBox message={latest.error} onRetry={latest.reload} /> : null}

      {!result ? (
        latest.loading ? <Skeleton height={200} /> : <Empty title="아직 돌린 적이 없습니다">실행하면 창마다 순손익과 최대 낙폭을 내고, 시작일에 따라 결과가 무너지지 않는지 봅니다.</Empty>
      ) : (
        <RollingResult result={result} />
      )}
    </Panel>
  );
}

function RollingResult({ result }: { result: RollingBacktestRun }) {
  const passed = result.runs.filter((r) => r.passed).length;
  const maxAbs = niceCeil(Math.max(0, ...result.runs.flatMap((r) => r.windows.map((w) => Math.abs(w.netPnlKrw)))));
  const exits = Object.entries(result.exitByPath);
  return (
    <div className="tr-bt">
      <p className={`ms-verdict${passed > 0 ? " ms-verdict--pass" : ""}`}>
        <strong>{passed > 0 ? `통과한 실행 ${passed}개` : "통과한 실행 없음"}</strong>
        <span className="muted num">
          {" "}
          · {result.runs.length}개 중 {passed}개 · 기준 셋을 모두 채워야 통과
        </span>
      </p>
      <dl className="tr-stats ms-stats">
        <div><dt>기간</dt><dd className="num ms-nowrap">{result.from} ~ {result.to}</dd></div>
        <div><dt>진입 경로</dt><dd>{result.entryPaths.length === 0 ? "규칙대로" : result.entryPaths.map(pathText).join(" + ")}</dd></div>
        <div>
          <dt>매도 방식</dt>
          <dd>{exits.length === 0 ? "규칙대로" : exits.map(([id, p]) => (exits.length > 1 ? `${pathText(id)}: ${exitText(p)}` : exitText(p))).join(" · ")}</dd>
        </div>
        <div><dt>창</dt><dd className="num">{result.windowDays}일 · {result.stepTradingDays}거래일씩</dd></div>
        <div><dt>규칙 버전</dt><dd className="id">{result.ruleSetVersion}</dd></div>
        <div><dt>지수 일봉 (관문용)</dt><dd className="num"><IndexFacts bars={result.indexBars} errors={result.indexErrors} /></dd></div>
      </dl>
      {result.chartFilter ? <p className="muted">차트 거름망을 켜고 돌렸습니다.</p> : null}
      <IndexErrorLine errors={result.indexErrors} />
      <div className="ms-runs">
        {result.runs.map((r) => (
          <RollingRunView key={String(r.marketTrendGate)} run={r} maxAbs={maxAbs} />
        ))}
      </div>
      <p className="source-note ms-note">창들은 서로 많이 겹치므로 독립된 표본이 아니고 통계 검정도 아닙니다.</p>
      <details className="tr-sel__details">
        <summary>읽을 때 조심할 것</summary>
        <p className="source-note ms-note">
          창마다 한도 안에서 엔진 주기를 그대로 돌려, 시작일에 따라 결과가 무너지지 않는지를 봅니다. 구성 종목은 오늘 기준(생존 편향)이고 체결은 낙관적입니다. 주문은 나가지 않습니다.
        </p>
      </details>
    </div>
  );
}

const STRIP_W = 600;
const STRIP_H = 72;

function RollingRunView({ run, maxAbs }: { run: RollingRun; maxAbs: number }) {
  const criteria = rollingCriteria(run);
  const bars = windowBars(run.windows.map((w) => w.netPnlKrw), STRIP_W, STRIP_H, maxAbs);
  const half = STRIP_H / 2;
  const medianY = run.medianNetPnlKrw == null || maxAbs === 0 ? null : half - Math.max(-half, Math.min(half, (run.medianNetPnlKrw / maxAbs) * half));
  const first = run.windows[0];
  const last = run.windows[run.windows.length - 1];
  return (
    <section className="ms-run" aria-label={`시장 ${gateLabel(run.marketTrendGate)}`}>
      <h3 className="ms-run__head">
        시장 추세 {gateLabel(run.marketTrendGate)}
        <Mark met={run.passed} verdict />
      </h3>
      <ul className="ms-crit">
        {criteria.map((c) => (
          <li key={c.id} className={c.met ? "" : "ms-miss"}>
            <span className="ms-crit__label">{c.label}</span>
            <span className="ms-crit__val num">{c.value}</span>
            <Mark met={c.met} />
          </li>
        ))}
      </ul>
      {bars.length === 0 ? (
        <p className="muted">창이 없습니다.</p>
      ) : (
        <figure className="ms-strip">
          <div className="ms-strip__plot">
            <span className="ms-strip__y ms-strip__y--top num">{formatKrwShort(maxAbs, true)}</span>
            <span className="ms-strip__y ms-strip__y--mid num">0</span>
            <span className="ms-strip__y ms-strip__y--bottom num">{formatKrwShort(-maxAbs, true)}</span>
            <svg viewBox={`0 0 ${STRIP_W} ${STRIP_H}`} preserveAspectRatio="none" role="img" aria-label={`창 ${run.windowCount}개의 순손익, 플러스 ${run.positiveWindows}개, 중앙값 ${formatKrw(run.medianNetPnlKrw, true)}`}>
              {bars.map((b, i) => {
                const w = run.windows[i]!;
                return (
                  <rect key={w.from} x={b.x + 0.5} width={Math.max(1, b.width - 1)} y={b.y} height={Math.max(b.height, 0.5)} className={`ms-strip__bar ms-strip__bar--${b.tone}`}>
                    <title>{`${w.from} ~ ${w.to} · 순손익 ${formatKrw(w.netPnlKrw, true)} · 거래 ${w.tradeCount}건 · 최대 낙폭 ${formatKrw(w.maxDrawdownKrw)}`}</title>
                  </rect>
                );
              })}
              <line x1="0" x2={STRIP_W} y1={half} y2={half} className="ms-strip__zero" />
              {medianY != null ? <line x1="0" x2={STRIP_W} y1={medianY} y2={medianY} className="ms-strip__median" /> : null}
            </svg>
          </div>
          <figcaption className="muted num">
            <span>{first?.from} 시작</span>
            <span>창별 순손익 · 점선은 중앙값</span>
            <span>{last?.from} 시작</span>
          </figcaption>
        </figure>
      )}
    </section>
  );
}
