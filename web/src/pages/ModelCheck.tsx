import { useCallback, useEffect, useRef, useState } from "react";
import { api } from "../api/client";
import { sampleModelCheckLabels, sampleModelCheckQueue, sampleModelCheckReport, sampleModelCheckStatus } from "../api/sample";
import type { MarketCode } from "../api/types";
import type { LabelEntry, LabelQueueItem, LabelValue, ModelCheckReport, ModelCheckStatus, ModelScore } from "../api/types.modelcheck";
import { Empty, ErrorBox, PageHead, Panel, Segmented, Skeleton } from "../components/ui";
import { combineDisconnected } from "../lib/apiState";
import { cssPercent, formatDateTime, formatRatio, formatRelativeTime } from "../lib/format";
import { LABEL_TEXT, bumpStatus, cellIntensity, isTypingTarget, modelLabel, pairKey, progressRatio, progressText, shortcutFor } from "../lib/modelCheck";
import { useAction, useApi, useNow, useSessionState } from "../lib/useApi";

type Tab = "label" | "result";
type MarketFilter = "ALL" | MarketCode;

const VALUES: LabelValue[] = ["POSITIVE", "NEGATIVE", "NEUTRAL"];
const TONE: Record<LabelValue, string> = { POSITIVE: "up", NEGATIVE: "down", NEUTRAL: "neutral" };
const MARKET_NAME: Record<MarketCode, string> = { KR: "국내", US: "미국" };
/** 이 건수보다 적으면 정확도가 크게 흔들린다는 안내를 붙인다. */
const SMALL_SAMPLE = 30;

export function ModelCheck() {
  const [tab, setTab] = useSessionState<Tab>("modelCheck.tab", "label");
  const status = useApi(() => api.modelCheckStatus(), () => sampleModelCheckStatus(), [], 5 * 60_000);
  // 정답을 붙이는 즉시 숫자가 움직이도록 서버 값을 복사해 두고 직접 바꾼다. 서버 값이 새로 오면 그것으로 덮는다.
  const [progress, setProgress] = useState<ModelCheckStatus | null>(null);
  useEffect(() => {
    if (status.data) setProgress(status.data);
  }, [status.data]);
  const bump = useCallback((market: MarketCode, delta: 1 | -1) => setProgress((p) => (p ? bumpStatus(p, market, delta) : p)), []);
  const [resultVersion, setResultVersion] = useState(0);

  return (
    <>
      <PageHead title="모델 확인" asOf={status.loadedAt} asOfLabel="불러옴" sample={status.sample} disconnected={combineDisconnected([status])} loading={status.loading} onRefresh={status.reload}>
        <div className="tabs" role="tablist" aria-label="모델 확인 화면">
          {(
            [
              ["label", "정답 표시"],
              ["result", "모델별 결과"],
            ] as const
          ).map(([id, text]) => (
            <button
              key={id}
              type="button"
              role="tab"
              id={`mc-tab-${id}`}
              aria-selected={tab === id}
              aria-controls={`mc-panel-${id}`}
              tabIndex={tab === id ? 0 : -1}
              className="tabs__tab"
              onClick={() => setTab(id)}
              onKeyDown={(e) => {
                if (e.key !== "ArrowRight" && e.key !== "ArrowLeft") return;
                e.preventDefault();
                const next = tab === "label" ? "result" : "label";
                setTab(next);
                requestAnimationFrame(() => document.getElementById(`mc-tab-${next}`)?.focus());
              }}
            >
              {text}
            </button>
          ))}
        </div>
      </PageHead>
      {status.error ? <ErrorBox message={status.error} onRetry={status.reload} /> : null}
      <Progress status={progress} />
      <div role="tabpanel" id={`mc-panel-${tab}`} aria-labelledby={`mc-tab-${tab}`}>
        {tab === "label" ? (
          <LabelTab onBump={bump} onChanged={() => setResultVersion((v) => v + 1)} onGoResult={() => setTab("result")} />
        ) : (
          <ResultTab version={resultVersion} onGoLabel={() => setTab("label")} />
        )}
      </div>
    </>
  );
}

/** 시장마다 목표 건수까지 얼마나 왔는지. 둘 다 채우면 관문 통과(ADR-0019). */
function Progress({ status }: { status: ModelCheckStatus | null }) {
  if (!status) return <Skeleton height={44} />;
  const rows: [string, number][] = [
    ["국내", status.labeledKr],
    ["미국", status.labeledUs],
  ];
  return (
    <section className="mc-progress" aria-label="정답 표시 진행">
      <p className="mc-progress__text num" aria-live="polite">
        {progressText(status)}
        {status.done ? <strong className="mc-progress__done">관문 통과</strong> : null}
      </p>
      <div className="mc-progress__bars">
        {rows.map(([name, n]) => (
          <div
            key={name}
            className="mc-meter"
            role="progressbar"
            aria-label={`${name} 정답 표시`}
            aria-valuemin={0}
            aria-valuemax={status.targetPerMarket}
            aria-valuenow={Math.min(n, status.targetPerMarket)}
          >
            <span className="mc-meter__fill" style={{ width: cssPercent(progressRatio(n, status.targetPerMarket)) }} />
          </div>
        ))}
      </div>
    </section>
  );
}

interface HistoryEntry {
  item: LabelQueueItem;
  value: LabelValue;
}

function LabelTab({ onBump, onChanged, onGoResult }: { onBump: (m: MarketCode, d: 1 | -1) => void; onChanged: () => void; onGoResult: () => void }) {
  const [market, setMarket] = useState<MarketFilter>("ALL");
  const queue = useApi(
    () => api.modelCheckQueue(market === "ALL" ? undefined : market, 20),
    () => sampleModelCheckQueue(market === "ALL" ? undefined : market),
    [market],
  );
  const [history, setHistory] = useState<HistoryEntry[]>([]);
  const [skipped, setSkipped] = useState<Set<string>>(() => new Set());
  const [recentVersion, setRecentVersion] = useState(0);
  const action = useAction();
  const [notice, setNotice] = useState<string | null>(null);

  const labeled = new Set(history.map((h) => pairKey(h.item.articleId, h.item.target.symbol, h.item.target.market)));
  const keyOf = (i: LabelQueueItem) => pairKey(i.articleId, i.target.symbol, i.target.market);
  const pending = (queue.data ?? []).filter((i) => !labeled.has(keyOf(i)) && !skipped.has(keyOf(i)));
  const current = pending[0] ?? null;
  const sample = queue.sample;

  // 남은 게 두 건 이하이면 새로 받아 온다. 건너뛴 건 서버가 모르므로 화면이 기억해 둔다.
  const reloadRef = useRef(queue.reload);
  reloadRef.current = queue.reload;
  useEffect(() => {
    if (!queue.loading && !queue.sample && queue.data && pending.length <= 2 && pending.length < queue.data.length) reloadRef.current();
  }, [pending.length, queue.loading, queue.sample, queue.data]);

  const label = useCallback(
    async (value: LabelValue) => {
      if (!current) return;
      const item = current;
      setNotice(null);
      setHistory((h) => [...h, { item, value }]);
      onBump(item.target.market, 1);
      // 서버에 닿지 않는 예시 모드에서는 저장하지 않고 화면만 넘어간다.
      if (sample) return;
      const ok = await action.run(() => api.putLabel({ articleId: item.articleId, target: { symbol: item.target.symbol, market: item.target.market } }, value));
      if (ok) {
        setRecentVersion((v) => v + 1);
        onChanged();
      } else {
        setHistory((h) => h.filter((x) => x.item !== item));
        onBump(item.target.market, -1);
      }
    },
    [current, sample, action, onBump, onChanged],
  );

  const skip = useCallback(() => {
    if (!current) return;
    setNotice(null);
    setSkipped((s) => new Set(s).add(keyOf(current)));
  }, [current]);

  const undo = useCallback(async () => {
    const last = history[history.length - 1];
    if (!last) return;
    setHistory((h) => h.slice(0, -1));
    onBump(last.item.target.market, -1);
    setNotice(`되돌렸습니다: ${last.item.title}`);
    if (sample) return;
    const ok = await action.run(() => api.deleteLabel({ articleId: last.item.articleId, target: { symbol: last.item.target.symbol, market: last.item.target.market } }));
    if (ok) {
      setRecentVersion((v) => v + 1);
      onChanged();
    } else {
      setHistory((h) => [...h, last]);
      onBump(last.item.target.market, 1);
    }
  }, [history, sample, action, onBump, onChanged]);

  // 1 호재 / 2 악재 / 3 중립 / Space 건너뛰기 / U 되돌리기
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.repeat || isTypingTarget(e.target)) return;
      const act = shortcutFor(e);
      if (!act) return;
      // 단추나 링크에 초점이 있을 때의 Space는 그 단추를 누르는 뜻이다.
      if (act.type === "skip" && e.target instanceof HTMLElement && ["BUTTON", "A"].includes(e.target.tagName)) return;
      e.preventDefault();
      if (act.type === "label") void label(act.value);
      else if (act.type === "skip") skip();
      else void undo();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [label, skip, undo]);

  return (
    <>
      <p className="mc-blind" role="note">
        <strong>AI 판정은 이 탭에 나오지 않습니다.</strong> 정답을 먼저 정해야 모델 답에 끌려가지 않습니다.
      </p>
      <div className="mc-toolbar">
        <Segmented
          label="시장"
          options={[
            { value: "ALL" as MarketFilter, label: "전체" },
            { value: "KR" as MarketFilter, label: "국내" },
            { value: "US" as MarketFilter, label: "미국" },
          ]}
          value={market}
          onChange={setMarket}
        />
        <button type="button" className="btn" onClick={undo} disabled={history.length === 0 || action.busy}>
          되돌리기 <kbd>U</kbd>
        </button>
      </div>
      {queue.error ? <ErrorBox message={queue.error} onRetry={queue.reload} /> : null}
      {action.error ? (
        <div className="error-box" role="alert">
          저장하지 못했습니다: {action.error}
        </div>
      ) : null}
      {sample ? <p className="source-note">예시 데이터라서 표시한 정답을 저장하지 않습니다.</p> : null}
      {notice ? (
        <p className="source-note" role="status">
          {notice}
        </p>
      ) : null}

      {queue.loading && !queue.data ? (
        <Skeleton height={300} />
      ) : current ? (
        <article className="mc-card" aria-labelledby="mc-title">
          <div className="mc-card__meta">
            <span className="mc-target">
              <span className="mc-target__market">{MARKET_NAME[current.target.market]}</span>
              <strong>{current.target.name}</strong>
              {current.target.symbol ? <span className="id muted">{current.target.symbol}</span> : null}
            </span>
            <span className="muted num">
              {current.publisher ? `${current.publisher} · ` : ""}
              {formatDateTime(current.publishedAt)}
            </span>
          </div>
          <h2 id="mc-title" className="mc-card__title">
            {current.title}
          </h2>
          {current.summary ? <p className="mc-card__summary">{current.summary}</p> : null}
          <a className="mc-card__link" href={current.url} target="_blank" rel="noopener noreferrer">
            원문 열기<span className="sr-only"> (새 탭)</span>
          </a>
          <p className="mc-ask">
            이 기사는 <strong>{current.target.name}</strong>에게 어떤 소식입니까?
          </p>
          <div className="mc-actions" role="group" aria-label="정답">
            {VALUES.map((v, i) => (
              <button key={v} type="button" className={`mc-btn mc-btn--${TONE[v]}`} onClick={() => void label(v)} disabled={action.busy && !sample}>
                {LABEL_TEXT[v]}
                <kbd>{i + 1}</kbd>
              </button>
            ))}
            <button type="button" className="mc-btn mc-btn--skip" onClick={skip}>
              건너뛰기
              <kbd>Space</kbd>
            </button>
          </div>
          <p className="mc-card__count muted">대기 {pending.length}건 이상 · 이번에 {history.length}건 표시</p>
        </article>
      ) : (
        <Empty title={skipped.size > 0 ? "건너뛴 것 말고는 남은 기사가 없습니다" : "정답을 붙일 기사가 없습니다"}>
          판정이 끝난 기사가 쌓이면 여기에 나옵니다. 소급 판정만 있는 기사는 나오지 않습니다.{" "}
          {skipped.size > 0 ? (
            <button type="button" className="btn" onClick={() => setSkipped(new Set())}>
              건너뛴 기사 다시 보기
            </button>
          ) : null}
          {history.length > 0 ? (
            <button type="button" className="btn" onClick={onGoResult}>
              결과 보기
            </button>
          ) : null}
        </Empty>
      )}

      <RecentLabels version={recentVersion} disabled={sample} onBump={onBump} onChanged={onChanged} />
    </>
  );
}

/** 이미 붙인 정답. 잘못 누른 것을 여기서 고치거나 지운다. */
function RecentLabels({ version, disabled, onBump, onChanged }: { version: number; disabled: boolean; onBump: (m: MarketCode, d: 1 | -1) => void; onChanged: () => void }) {
  const recent = useApi(() => api.modelCheckLabels(15), () => sampleModelCheckLabels(), [version]);
  const now = useNow();
  const action = useAction();

  const change = async (e: LabelEntry, value: LabelValue) => {
    if (disabled || value === e.label) return;
    const ok = await action.run(() => api.putLabel({ articleId: e.articleId, target: { symbol: e.target.symbol, market: e.target.market } }, value, e.note ?? undefined));
    if (ok) {
      recent.reload();
      onChanged();
    }
  };
  const remove = async (e: LabelEntry) => {
    if (disabled) return;
    const ok = await action.run(() => api.deleteLabel({ articleId: e.articleId, target: { symbol: e.target.symbol, market: e.target.market } }));
    if (ok) {
      onBump(e.target.market, -1);
      recent.reload();
      onChanged();
    }
  };

  return (
    <Panel title="최근에 표시한 정답" meta="잘못 누른 것은 여기서 고칩니다">
      {action.error ? (
        <div className="error-box" role="alert">
          {action.error}
        </div>
      ) : null}
      {recent.error ? <ErrorBox message={recent.error} onRetry={recent.reload} /> : null}
      {recent.data && recent.data.length === 0 ? <Empty title="아직 표시한 정답이 없습니다" /> : null}
      {recent.data && recent.data.length > 0 ? (
        <ul className="mc-recent">
          {recent.data.map((e) => (
            <li key={pairKey(e.articleId, e.target.symbol, e.target.market)} className="mc-recent__row">
              <div className="mc-recent__body">
                <span className="mc-recent__title">{e.title ?? "기사를 찾지 못했습니다"}</span>
                <span className="muted num">
                  {MARKET_NAME[e.target.market]} · {e.target.name} · {formatRelativeTime(e.labeledAt, now)}
                  {e.revision > 1 ? ` · ${e.revision}번째 수정` : ""}
                </span>
              </div>
              <div className="mc-recent__ctl" role="group" aria-label={`${e.title ?? "기사"} 정답 고치기`}>
                {VALUES.map((v) => (
                  <button
                    key={v}
                    type="button"
                    className={`mc-chip mc-chip--${TONE[v]}`}
                    aria-pressed={e.label === v}
                    disabled={disabled || action.busy}
                    onClick={() => void change(e, v)}
                  >
                    {LABEL_TEXT[v]}
                  </button>
                ))}
                <button type="button" className="mc-chip mc-chip--del" disabled={disabled || action.busy} onClick={() => void remove(e)}>
                  지우기
                </button>
              </div>
            </li>
          ))}
        </ul>
      ) : null}
    </Panel>
  );
}

function ResultTab({ version, onGoLabel }: { version: number; onGoLabel: () => void }) {
  const report = useApi(() => api.modelCheckReport(), () => sampleModelCheckReport(), [version], 5 * 60_000);
  const [selected, setSelected] = useState<string | null>(null);

  if (report.error) return <ErrorBox message={report.error} onRetry={report.reload} />;
  if (report.loading && !report.data) return <Skeleton height={320} />;
  const d: ModelCheckReport | null = report.data;
  if (!d) return null;
  if (d.nLabeled === 0 || d.models.length === 0) {
    return (
      <Empty title="아직 비교할 정답이 없습니다">
        {d.nLabeled === 0 ? "정답을 표시하면 모델별 결과가 여기에 나옵니다. " : "정답을 붙인 기사에 모델 판정이 아직 없습니다. "}
        <button type="button" className="btn btn--primary" onClick={onGoLabel}>
          정답 표시하러 가기
        </button>
      </Empty>
    );
  }
  const key = (m: ModelScore) => `${m.modelId}|${m.promptVersion}`;
  const model = d.models.find((m) => key(m) === selected) ?? d.models[0]!;

  return (
    <>
      <p className="page-head__meta">
        정답 {d.nLabeled}건과 비교 · 한 모델이 같은 기사에 여러 번 판정했으면 소급이 아닌 가장 이른 판정만 씁니다
      </p>
      <Panel title="모델별" meta={report.loadedAt ? `${formatDateTime(report.loadedAt)} 불러옴` : undefined}>
        <div className="table-wrap">
          <table className="table">
            <thead>
              <tr>
                <th scope="col">판정 모델 · 프롬프트</th>
                <th scope="col" className="r">
                  정답 건수
                </th>
                <th scope="col" className="r">
                  판정한 건수
                </th>
                <th scope="col" className="r">
                  판단 보류
                </th>
                <th scope="col" className="r">
                  정확도
                </th>
                <th scope="col" className="r">
                  채점 건수
                </th>
              </tr>
            </thead>
            <tbody>
              {d.models.map((m) => (
                <tr key={key(m)} className={m === model ? "mc-row--on" : undefined}>
                  <th scope="row" className="id mc-rowhead">
                    <button type="button" className="mc-pick" aria-pressed={m === model} onClick={() => setSelected(key(m))}>
                      {modelLabel(m)}
                    </button>
                  </th>
                  <td className="r num">{m.nLabeled}</td>
                  <td className="r num">{m.nJudged}</td>
                  <td className="r num">
                    {m.nWithheld} <span className="muted">({formatRatio(m.withheldRate)})</span>
                  </td>
                  <td className="r num" style={{ fontWeight: 600 }}>
                    {formatRatio(m.accuracy)}
                  </td>
                  <td className="r num">{m.nScored}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        <p className="source-note">정확도는 판단 보류를 뺀 건에서 잽니다. 판단 보류 비율이 높으면 정확도가 좋아 보일 수 있어 함께 봅니다.</p>
      </Panel>

      <h2 className="mc-detail-title">
        {modelLabel(model)} <span className="muted">자세히</span>
      </h2>
      {model.nScored < SMALL_SAMPLE ? (
        <p className="mc-warn" role="note">
          채점 건수가 {model.nScored}건이라 숫자가 크게 흔들립니다. 시장마다 100건을 채운 뒤에 판단하세요.
        </p>
      ) : null}
      <div className="grid-2">
        <Panel title="혼동 행렬" meta="가로가 모델 답, 세로가 정답">
          <Confusion model={model} labels={d.labels} />
        </Panel>
        <Panel title="시장별">
          <table className="table">
            <thead>
              <tr>
                <th scope="col">시장</th>
                <th scope="col" className="r">
                  정답
                </th>
                <th scope="col" className="r">
                  판정
                </th>
                <th scope="col" className="r">
                  보류
                </th>
                <th scope="col" className="r">
                  정확도
                </th>
              </tr>
            </thead>
            <tbody>
              {model.byMarket.map((m) => (
                <tr key={m.market}>
                  <td>{MARKET_NAME[m.market]}</td>
                  <td className="r num">{m.nLabeled}</td>
                  <td className="r num">{m.nJudged}</td>
                  <td className="r num muted">{m.nWithheld}</td>
                  <td className="r num" style={{ fontWeight: 600 }}>
                    {formatRatio(m.accuracy)}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </Panel>
      </div>
      <Panel title="확률 구간별 (보정)" meta="판단 보류도 넣습니다">
        <Calibration model={model} />
      </Panel>
    </>
  );
}

function Confusion({ model, labels }: { model: ModelScore; labels: LabelValue[] }) {
  return (
    <>
      <table className="table mc-confusion">
        <thead>
          <tr>
            <td />
            {labels.map((l) => (
              <th key={l} scope="col" className="r">
                모델 <span className={`mc-tone-${TONE[l]}`}>{LABEL_TEXT[l]}</span>
              </th>
            ))}
            <th scope="col" className="r">
              재현율
            </th>
          </tr>
        </thead>
        <tbody>
          {labels.map((actual, r) => {
            const total = model.confusion[r]?.reduce((a, b) => a + b, 0) ?? 0;
            return (
              <tr key={actual}>
                <th scope="row">
                  정답 <span className={`mc-tone-${TONE[actual]}`}>{LABEL_TEXT[actual]}</span>
                </th>
                {labels.map((_, c) => {
                  const n = model.confusion[r]?.[c] ?? 0;
                  const k = cellIntensity(n, total);
                  return (
                    <td
                      key={c}
                      className={`r num mc-cell${r === c ? " mc-cell--hit" : ""}`}
                      style={{ background: r === c ? `rgb(201 242 107 / ${k})` : `rgb(255 255 255 / ${k / 3})` }}
                    >
                      {n}
                    </td>
                  );
                })}
                <td className="r num">{formatRatio(model.classes[r]?.recall)}</td>
              </tr>
            );
          })}
          <tr>
            <th scope="row">정밀도</th>
            {labels.map((_, c) => (
              <td key={c} className="r num">
                {formatRatio(model.classes[c]?.precision)}
              </td>
            ))}
            <td />
          </tr>
        </tbody>
      </table>
      <p className="source-note">연두 칸이 맞힌 건수(대각선). 판단 보류는 뺍니다. 정밀도는 그 답을 낸 것 중 맞은 비율, 재현율은 그 정답 중 맞힌 비율입니다.</p>
    </>
  );
}

function Calibration({ model }: { model: ModelScore }) {
  return (
    <table className="table">
      <thead>
        <tr>
          <th scope="col">확률 구간</th>
          <th scope="col" className="r">
            건수
          </th>
          <th scope="col" className="r">
            맞은 건수
          </th>
          <th scope="col" className="r">
            정확도
          </th>
          <th scope="col" style={{ width: "40%" }}>
            정확도와 구간 가운데 확률
          </th>
        </tr>
      </thead>
      <tbody>
        {model.calibration.map((b) => {
          const [lo, hi] = b.key.split("-").map(Number);
          const mid = lo != null && hi != null ? (lo + hi) / 2 : null;
          return (
            <tr key={b.key} className={b.n === 0 ? "is-quiet" : undefined}>
              <td className="num">{b.key.replace("-", " ~ ")}</td>
              <td className="r num">{b.n}</td>
              <td className="r num">{b.correct}</td>
              <td className="r num" style={{ fontWeight: 600 }}>
                {formatRatio(b.accuracy)}
              </td>
              <td style={{ verticalAlign: "middle" }}>
                <div className="calib" role="img" aria-label={b.accuracy == null ? "값 없음" : `정확도 ${formatRatio(b.accuracy)}, 기대 ${mid != null ? formatRatio(mid) : "—"}`}>
                  {b.accuracy != null ? <span className="calib__bar" style={{ width: cssPercent(b.accuracy) }} /> : null}
                  {mid != null ? <span className="calib__expect" style={{ left: cssPercent(mid) }} /> : null}
                </div>
              </td>
            </tr>
          );
        })}
      </tbody>
    </table>
  );
}
