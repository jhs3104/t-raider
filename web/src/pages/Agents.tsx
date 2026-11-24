import { useEffect, useMemo, type ReactNode } from "react";
import { api } from "../api/client";
import { sampleAgentAccuracy, sampleAgentFlow, sampleAgentMessages, sampleAgentSummary } from "../api/sample";
import type {
  AgentAccuracy,
  AgentAccuracyRow,
  AgentFlow,
  AgentKind,
  AgentMessage,
  AgentSummary,
  DeliberationComparison,
  DeliberationFlow,
  FlowJudgment,
  MoodBaseline,
  SameEventCell,
} from "../api/types";
import { ChipGroup, Empty, ErrorBox, PageHead, Panel, Segmented, Skeleton } from "../components/ui";
import {
  AGENT_LABEL,
  AGENT_ORDER,
  JUDGMENT_CELL_LABEL,
  STEP_LABEL,
  VARIANT_LABEL,
  challengeLabel,
  detailTags,
  flowStages,
  followUpView,
  formatExcess,
  formatHits,
  formatLatency,
  formatSignedP,
  groupPairRows,
  isDeliberationEmpty,
  isRejectedRateHigh,
  messageLabel,
  moodNumbers,
  notEligibleLabel,
  pairRowLabel,
  probabilityPath,
  rejectionReasonLabel,
  requestLabel,
  reviewDetails,
  type FlowStage,
  type FollowUpView,
} from "../lib/agents";
import { combineDisconnected } from "../lib/apiState";
import { formatClock, formatNumber, formatPrice, formatRatio, formatRelativeTime, formatShortDateTime, verdictTone, type Tone } from "../lib/format";
import { orderStatusLabel } from "../lib/trading";
import { useApi, useNow, useSessionState } from "../lib/useApi";

type AgentFilter = AgentKind | "ALL";

const SOURCE_LABEL: Record<string, string> = {
  NAVER_NEWS: "네이버 뉴스",
  DART: "DART",
  EDGAR: "EDGAR",
  KIS_NEWS_KR: "한국투자 뉴스",
  KIS_NEWS_US: "한국투자 해외 뉴스",
  YONHAP_RSS: "연합뉴스",
};

const SIDE_LABEL: Record<string, string> = { BUY: "매수", SELL: "매도" };
const MARKET_LABEL: Record<string, string> = { KR: "국내", US: "미국" };

export function Agents() {
  const [sinceHours, setSinceHours] = useSessionState<number>("agents.sinceHours", 24);
  const [filter, setFilter] = useSessionState<AgentFilter>("agents.filter", "ALL");
  const [selected, setSelected] = useSessionState<string | null>("agents.selected", null);

  const summary = useApi(() => api.agentSummary(sinceHours), () => sampleAgentSummary(sinceHours), [sinceHours], 60_000);
  const agent = filter === "ALL" ? undefined : filter;
  const messages = useApi(() => api.agentMessages(agent, 50), () => sampleAgentMessages(agent), [agent], 60_000);
  const accuracy = useApi(() => api.agentAccuracy(), () => sampleAgentAccuracy(), [], 10 * 60_000);

  // 고른 메시지가 없거나 목록에서 사라졌으면 맨 위 메시지를 고른다. 흐름에서 다른 메시지로 옮겨 간 경우는 그대로 둔다.
  const list = messages.data;
  useEffect(() => {
    if (!list || list.length === 0) return;
    if (selected == null) setSelected(list[0]!.id);
  }, [list, selected, setSelected]);

  const flow = useApi<AgentFlow | null>(
    () => (selected ? api.agentFlow(selected) : Promise.resolve(null)),
    () => (selected ? sampleAgentFlow(selected) : null),
    [selected],
  );

  const sample = summary.sample || messages.sample || accuracy.sample || flow.sample;
  const reloadAll = () => {
    summary.reload();
    messages.reload();
    accuracy.reload();
    flow.reload();
  };

  return (
    <>
      <PageHead
        title="에이전트"
        asOf={summary.loadedAt}
        asOfLabel="불러옴"
        sample={sample}
        disconnected={combineDisconnected([summary, messages, accuracy, flow])}
        loading={summary.loading || messages.loading}
        onRefresh={reloadAll}
      >
        <Segmented
          label="상태 집계 기간"
          options={[
            { value: 24, label: "최근 24시간" },
            { value: 168, label: "최근 7일" },
          ]}
          value={sinceHours}
          onChange={setSinceHours}
        />
      </PageHead>
      <p className="page-head__meta">
        로컬 LLM이 역할마다 다른 프롬프트로 낸 메시지(공시 판정, 시장 분위기, 매매 의견과 그 협의의 검토)와 그 적중률. AI 판단은 판단 재료이고 주문은 규칙이 정합니다.
      </p>

      {summary.error ? <ErrorBox message={summary.error} onRetry={summary.reload} /> : null}
      {summary.loading && !summary.data ? <Skeleton height={180} /> : summary.data ? <StatusSection s={summary.data} /> : null}

      <Panel
        title="메시지와 흐름"
        meta={messages.loadedAt ? `${formatClock(messages.loadedAt)} 불러옴 · 최근 50건` : undefined}
        aside={
          <ChipGroup
            label="에이전트"
            hideLabel
            options={[{ value: "ALL" as AgentFilter, label: "전체" }, ...AGENT_ORDER.map((a) => ({ value: a as AgentFilter, label: AGENT_LABEL[a] }))]}
            value={filter}
            onChange={(v) => {
              setFilter(v);
              setSelected(null);
            }}
          />
        }
      >
        {messages.error ? <ErrorBox message={messages.error} onRetry={messages.reload} /> : null}
        <div className="ag-split">
          <MessageList list={list} loading={messages.loading} selected={selected} onSelect={setSelected} />
          <div className="ag-flow-col" aria-live="polite">
            {flow.error ? <ErrorBox message={flow.error} onRetry={flow.reload} /> : null}
            {flow.loading && !flow.data ? (
              <Skeleton height={360} />
            ) : flow.data ? (
              <Flow flow={flow.data} onSelect={setSelected} />
            ) : list && list.length === 0 ? null : (
              <Empty title="메시지를 고르면 흐름이 보입니다" />
            )}
          </div>
        </div>
      </Panel>

      {accuracy.error ? <ErrorBox message={accuracy.error} onRetry={accuracy.reload} /> : null}
      {accuracy.loading && !accuracy.data ? <Skeleton height={320} /> : accuracy.data ? <AccuracySection a={accuracy.data} loadedAt={accuracy.loadedAt} /> : null}
    </>
  );
}

// ---------- 상태 ----------

function StatusSection({ s }: { s: AgentSummary }) {
  const byAgent = new Map(s.agents.map((a) => [a.agent, a]));
  const rejections = s.rejections.filter((r) => r.count > 0);
  return (
    <>
      {s.alerts.length > 0 ? (
        <ul className="tr-alerts ag-alerts" role="alert">
          {s.alerts.map((a) => (
            <li key={a}>{a}</li>
          ))}
        </ul>
      ) : null}
      <div className="ag-top">
        <Panel
          title="에이전트 상태"
          meta={`${formatShortDateTime(s.since)} 이후`}
          aside={
            <span className="ag-llm">
              <span className="id">{s.llmModelId}</span>
              <span className={`tr-tag${s.llmEnabled ? "" : " tr-tag--warn"}`}>{s.llmEnabled ? "켜짐" : "꺼짐"}</span>
            </span>
          }
        >
          {!s.llmEnabled ? (
            <p className="source-note tr-warn">로컬 LLM 설정(OLLAMA_BASE_URL, OLLAMA_MODEL)이 비어 에이전트가 모두 꺼져 있습니다. 분위기는 숫자 점수만 냅니다.</p>
          ) : null}
          <div className="table-wrap">
            <table className="table">
              <thead>
                <tr>
                  <th scope="col">에이전트</th>
                  <th scope="col" className="r">
                    메시지
                  </th>
                  <th scope="col" className="r">
                    판단 보류
                  </th>
                  <th scope="col" className="r">
                    늦음
                  </th>
                  <th scope="col" className="r">
                    지연 p50
                  </th>
                  <th scope="col" className="r">
                    지연 p95
                  </th>
                  <th scope="col" className="r">
                    버린 출력
                  </th>
                </tr>
              </thead>
              <tbody>
                {AGENT_ORDER.map((kind) => {
                  const a = byAgent.get(kind);
                  if (!a) {
                    return (
                      <tr key={kind} className="is-quiet">
                        <th scope="row" className="ag-rowhead">
                          {AGENT_LABEL[kind]}
                        </th>
                        <td className="r" colSpan={6}>
                          기록 없음
                        </td>
                      </tr>
                    );
                  }
                  const high = isRejectedRateHigh(a.rejectedRate);
                  return (
                    <tr key={kind} className={a.messages === 0 && a.rejected === 0 ? "is-quiet" : undefined}>
                      <th scope="row" className="ag-rowhead">
                        {AGENT_LABEL[kind]}
                      </th>
                      <td className="r num">{formatNumber(a.messages)}</td>
                      <td className="r num">
                        {formatNumber(a.withheld)} <span className="muted">({formatRatio(a.withheldRate)})</span>
                      </td>
                      <td className="r num">{formatNumber(a.late)}</td>
                      <td className="r num">{formatLatency(a.latencyP50Ms)}</td>
                      <td className="r num">{formatLatency(a.latencyP95Ms)}</td>
                      <td className={`r num${high ? " tr-warn" : ""}`}>
                        {formatNumber(a.rejected)} ({formatRatio(a.rejectedRate)})
                        {high ? <span className="tr-tag tr-tag--warn">5% 넘음</span> : null}
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
          <p className="source-note ag-note">
            {rejections.length > 0
              ? `버린 출력 사유: ${rejections.map((r) => `${AGENT_LABEL[r.agent]} ${rejectionReasonLabel(r.reason)} ${r.count}`).join(" · ")}`
              : "버린 출력 없음."}{" "}
            판단 보류 비율은 메시지 가운데 확률이 기준값보다 낮은 것, 버린 출력 비율은 (버린 출력) / (메시지 + 버린 출력)입니다. 뉴스 판정은 적중률 화면에서 봅니다.
          </p>
        </Panel>
        <QueuePanel q={s.opinionQueue} />
      </div>
    </>
  );
}

function QueuePanel({ q }: { q: AgentSummary["opinionQueue"] }) {
  const notEligible = Object.entries(q.notEligible).filter(([, n]) => n > 0);
  return (
    <Panel title="의견 대기열" meta={q.at ? `${formatClock(q.at)} 확인` : "켜진 뒤 아직 훑지 않음"} aside={!q.enabled ? <span className="tr-tag">꺼짐</span> : undefined}>
      <dl className="tr-kv ag-queue">
        <div>
          <dt>대기</dt>
          <dd className="num">{q.queued}</dd>
        </div>
        <div>
          <dt>실행 중</dt>
          <dd className="num">{q.running}</dd>
        </div>
        <div>
          <dt>종목별 쉬는 시간</dt>
          <dd className="num">{q.waitingCooldown}</dd>
        </div>
        <div>
          <dt>미룸</dt>
          <dd className="num">{q.deferred}</dd>
        </div>
        <div>
          <dt>늦어서 건너뜀</dt>
          <dd className="num">{q.skippedLate}</dd>
        </div>
        <div className={q.droppedQueueFull > 0 ? "tr-warn" : undefined}>
          <dt>가득 차서 버림</dt>
          <dd className="num">{q.droppedQueueFull}</dd>
        </div>
        <div className={q.givenUp > 0 ? "tr-warn" : undefined}>
          <dt>포기</dt>
          <dd className="num">{q.givenUp}</dd>
        </div>
        <div>
          <dt>켜진 뒤 낸 의견</dt>
          <dd className="num">{formatNumber(q.opinionsSinceStart)}</dd>
        </div>
      </dl>
      {notEligible.length > 0 ? <p className="source-note ag-note">의견을 부르지 않은 묶음: {notEligible.map(([k, n]) => `${notEligibleLabel(k)} ${n}`).join(" · ")}</p> : null}
      {q.lastFailure ? <p className="source-note ag-note tr-warn">마지막 실패: {q.lastFailure}</p> : null}
    </Panel>
  );
}

// ---------- 메시지 목록 ----------

function MessageList({ list, loading, selected, onSelect }: { list: AgentMessage[] | null; loading: boolean; selected: string | null; onSelect: (id: string) => void }) {
  const now = useNow();
  if (!list) return loading ? <Skeleton height={360} /> : <div />;
  if (list.length === 0) {
    return (
      <Empty title="메시지가 없습니다">
        에이전트는 새 공시, 장 시작 전 분위기, 새 사건 묶음이 있을 때만 메시지를 냅니다. 로컬 LLM이 꺼져 있으면 비어 있습니다.
      </Empty>
    );
  }
  return (
    <ul className="ag-list" aria-label="최근 메시지">
      {list.map((m) => {
        const l = messageLabel(m.label);
        return (
          <li key={m.id}>
            <button type="button" className="ag-item" aria-pressed={m.id === selected} onClick={() => onSelect(m.id)}>
              <span className="ag-item__top">
                <Badge text={l.text} tone={l.tone} p={m.probability} withheld={m.withheld} pLabel={pLabelOf(m)} />
                <span className="ag-item__who">{AGENT_LABEL[m.agent] ?? m.agent}</span>
                {m.step ? <span className="ag-step">협의 {STEP_LABEL[m.step]}</span> : null}
                <span className="ag-item__time num">{formatRelativeTime(m.createdAt, now)}</span>
              </span>
              <span className="ag-item__subject">{subjectText(m)}</span>
              <span className="ag-item__meta">
                <span className="id">{m.modelId}</span>
                <span className="id">{m.promptVersion}</span>
                {m.withheld ? <span>판단 보류</span> : null}
                {m.late ? <span className="flag">늦음</span> : null}
              </span>
            </button>
          </li>
        );
      })}
    </ul>
  );
}

function subjectText(m: AgentMessage): string {
  if (m.symbol) return `${m.name ?? m.symbol} ${m.name ? m.symbol : ""}`.trim();
  return `${MARKET_LABEL[m.market] ?? m.market} 시장 전체${m.sessionDate ? ` · ${m.sessionDate} 매매일` : ""}`;
}

/** 검토 메시지의 확률은 검토가 제안한 확률(초안 + 조정)이다. */
const pLabelOf = (m: AgentMessage): string => (m.agent === "OPINION_REVIEW" ? "검토가 제안한 확률" : "확률");

function Badge({ text, tone, p, withheld, pLabel = "확률" }: { text: string; tone: Tone; p: number; withheld: boolean; pLabel?: string }) {
  const cls = withheld ? "verdict--withheld" : `verdict--${tone}`;
  const ps = p.toFixed(2);
  return (
    <span className={`verdict ${cls}`} aria-label={`${text}${withheld ? " (판단 보류)" : ""}, ${pLabel} ${ps}`}>
      <span aria-hidden="true">{text}</span>
      <span className="verdict__p num" aria-hidden="true">
        {ps}
      </span>
    </span>
  );
}

// ---------- 흐름 ----------

function Flow({ flow, onSelect }: { flow: AgentFlow; onSelect: (id: string) => void }) {
  const stages = useMemo(() => flowStages(flow), [flow]);
  const m = flow.message;
  return (
    <div className="ag-flow">
      <div className="ag-flow__head">
        <h3>
          {AGENT_LABEL[m.agent]} · {subjectText(m)}
        </h3>
        <span className="ag-legend">
          <span className="ag-legend__fact">사실</span>
          <span className="ag-legend__ai">AI 판단</span>
        </span>
      </div>
      <ol className="ag-stages">
        {stages.map((st) => (
          <li key={st.key} className={`ag-stage ag-stage--${st.kind}`}>
            <div className="ag-stage__label">
              <span>{st.title}</span>
              <span className="ag-stage__kind">{st.kind === "ai" ? "AI 판단" : "사실"}</span>
            </div>
            <div className="ag-stage__body">
              <StageBody stage={st} selectedId={m.id} onSelect={onSelect} ordersScanned={flow.ordersScanned} />
            </div>
          </li>
        ))}
      </ol>
      {flow.inputs.length === 0 ? <p className="source-note">입력 링크가 없습니다.</p> : null}
    </div>
  );
}

function StageBody({ stage, selectedId, onSelect, ordersScanned }: { stage: FlowStage; selectedId: string; onSelect: (id: string) => void; ordersScanned: number }) {
  switch (stage.key) {
    case "articles":
      return (
        <>
          {stage.clusters.length > 0 ? (
            <p className="ag-cluster">
              {stage.clusters.map((c) => (
                <span key={c.id}>
                  {c.trigger ? "이 의견을 부른 " : ""}사건 묶음 · {c.kind === "DISCLOSURE" ? "공시" : "뉴스"} {c.articleCount}건 · <span className="id">{c.algorithmVersion}</span>
                </span>
              ))}
            </p>
          ) : null}
          {stage.articles.length === 0 ? <p className="source-note">기사를 찾지 못했습니다.</p> : null}
          {stage.articles.map((a) => (
            <article key={a.id} className="ag-card ag-card--fact">
              <a className="ag-article" href={a.url} target="_blank" rel="noopener noreferrer">
                {a.title}
              </a>
              <span className="ag-card__meta">
                <span>{SOURCE_LABEL[a.sourceType] ?? a.sourceType}</span>
                {a.publisher && a.publisher !== a.sourceType ? <span>{a.publisher}</span> : null}
                <span className="num">{formatShortDateTime(a.publishedAt)} 발행</span>
              </span>
            </article>
          ))}
        </>
      );
    case "indicators":
      return (
        <div className="ag-card ag-card--fact">
          <ul className="ag-indicators">
            {stage.indicators.map((i) => (
              <li key={`${i.id}@${i.observedAt}`}>
                <span className="id">{i.id}</span>
                <span className="muted num">{i.observedAt && !Number.isNaN(Date.parse(i.observedAt)) ? `${formatShortDateTime(i.observedAt)} 관측` : (i.observedAt ?? "")}</span>
              </li>
            ))}
          </ul>
        </div>
      );
    case "judgments":
      return (
        <>
          {stage.judgments.map((j) => (
            <JudgmentCard key={j.id} j={j} />
          ))}
          {stage.messages.map((msg) => (
            <MessageCard key={msg.id} m={msg} selected={msg.id === selectedId} onSelect={onSelect} />
          ))}
        </>
      );
    case "opinion":
      return (
        <>
          {stage.deliberation ? <DeliberationChain d={stage.deliberation} selectedId={selectedId} onSelect={onSelect} /> : null}
          {stage.messages.map((msg) => (
            <MessageCard key={msg.id} m={msg} selected={msg.id === selectedId} onSelect={onSelect} />
          ))}
        </>
      );
    case "mood":
      return (
        <>
          {stage.messages.map((msg) => (
            <MessageCard key={msg.id} m={msg} selected={msg.id === selectedId} onSelect={onSelect} />
          ))}
        </>
      );
    case "orders":
      if (stage.orders.length === 0) {
        return <p className="source-note">이어진 모의 주문이 없습니다 (최근 주문 {ordersScanned}건 확인). 의견 경로는 확률 0.8 이상 매수 의견에 규칙 조건이 맞을 때만 삽니다.</p>;
      }
      return (
        <>
          {stage.orders.map((o) => (
            <div key={o.id} className="ag-card ag-card--fact ag-order">
              <span className={`ag-order__side ${o.side === "BUY" ? "up" : "down"}`}>{SIDE_LABEL[o.side] ?? o.side}</span>
              <span className="num">
                {o.symbol} · {formatNumber(o.quantity)}주 · {formatPrice(o.fillPrice ?? o.limitPrice, o.market)}
              </span>
              <span className="ag-card__meta">
                <span>{o.mode === "PAPER" ? "모의" : o.mode}</span>
                <span>{orderStatusLabel(o.status)}</span>
                <span className="id">{o.ruleId}</span>
                <span className="num">{formatShortDateTime(o.createdAt)}</span>
              </span>
            </div>
          ))}
        </>
      );
  }
}

function JudgmentCard({ j }: { j: FlowJudgment }) {
  const tone = verdictTone(j.verdict, j.withheld);
  return (
    <div className="ag-card ag-card--ai">
      <div className="ag-card__head">
        <Badge text={j.label} tone={tone} p={j.probability} withheld={j.withheld} />
        <span className="ag-card__what">뉴스 판정</span>
        <ModelLine modelId={j.modelId} promptVersion={j.promptVersion} />
      </div>
      <span className="ag-card__meta">
        <span className="num">{formatShortDateTime(j.judgedAt)} 판정</span>
        {j.withheld ? <span>판단 보류</span> : null}
        {j.late ? <span className="flag">늦은 판정</span> : null}
      </span>
      {j.reason ? (
        <p className="ai-note">
          <span className="ai-note__by">근거 · {j.modelId}</span>
          {j.reason}
        </p>
      ) : null}
    </div>
  );
}

function MessageCard({
  m,
  selected,
  onSelect,
  inChain = false,
  draftP = null,
  note = null,
}: {
  m: AgentMessage;
  selected: boolean;
  onSelect: (id: string) => void;
  /** 협의 줄 안의 카드. 단계 이름이 왼쪽에 있으므로 종목과 단계를 다시 적지 않는다. */
  inChain?: boolean;
  /** 검토 카드에 "초안 0.81 → 제안 0.71"을 적을 초안 확률. */
  draftP?: number | null;
  note?: string | null;
}) {
  const l = messageLabel(m.label);
  const review = m.agent === "OPINION_REVIEW" ? reviewDetails(m.details) : null;
  const tags = review ? [] : detailTags(m.details);
  const mood = m.agent === "MARKET_MOOD" ? moodNumbers(m.details) : null;
  return (
    <div className={`ag-card ag-card--ai${selected ? " is-selected" : ""}`}>
      <div className="ag-card__head">
        <Badge text={l.text} tone={l.tone} p={m.probability} withheld={m.withheld} pLabel={pLabelOf(m)} />
        <span className="ag-card__what">
          {AGENT_LABEL[m.agent] ?? m.agent}
          {!inChain && m.step ? ` · 협의 ${STEP_LABEL[m.step]}` : ""}
          {!inChain && m.symbol ? ` · ${m.name ?? m.symbol}` : ""}
        </span>
        <ModelLine modelId={m.modelId} promptVersion={m.promptVersion} />
        {selected ? (
          <span className="ag-card__here">고른 메시지</span>
        ) : (
          <button type="button" className="ag-card__go" onClick={() => onSelect(m.id)}>
            이 메시지의 흐름
          </button>
        )}
      </div>
      {note ? <p className="ag-card__note">{note}</p> : null}
      <span className="ag-card__meta">
        <span className="num">{formatShortDateTime(m.createdAt)}</span>
        <span className="num">기준값 {m.threshold.toFixed(2)}</span>
        {m.withheld ? <span>판단 보류</span> : null}
        {m.late ? <span className="flag">늦음</span> : null}
        {m.latencyMs != null ? <span className="num">{formatLatency(m.latencyMs)}</span> : null}
        {tags.map((t) => (
          <span key={t}>{t}</span>
        ))}
      </span>
      {mood && (mood.numericScore != null || mood.llmState) ? (
        <p className="ag-card__meta ag-mood">
          {mood.numericScore != null ? (
            <span className="num">
              분위기 점수(규칙 {m.ruleVersion ?? "—"}) {mood.numericScore.toFixed(2)} → {mood.numericState ? messageLabel(mood.numericState).text : "—"}
            </span>
          ) : null}
          <span>LLM {mood.llmState ? messageLabel(mood.llmState).text : "실패 또는 없음"}</span>
          {mood.combinedScore != null ? <span className="num">합친 점수 {mood.combinedScore.toFixed(2)}</span> : null}
        </p>
      ) : null}
      {review ? <ReviewFields r={review} p={m.probability} draftP={draftP} /> : null}
      {m.reasons.length > 0 ? (
        <div className="ai-note">
          <span className="ai-note__by">모델이 쓴 근거 · {m.modelId}</span>
          <ul className="ag-reasons">
            {m.reasons.map((r, i) => (
              <li key={i}>{r}</li>
            ))}
          </ul>
        </div>
      ) : null}
    </div>
  );
}

// ---------- 협의 (ADR-0022) ----------

/** 협의 한 벌: 초안 → 검토 → 되묻기 결과(사실) → 최종. 단계마다 사실/AI 모양을 흐름 단계와 같게 둔다. */
function DeliberationChain({ d, selectedId, onSelect }: { d: DeliberationFlow; selectedId: string; onSelect: (id: string) => void }) {
  const step = (s: "DRAFT" | "REVIEW" | "FINAL") => d.steps.find((m) => m.step === s) ?? null;
  const draft = step("DRAFT");
  const review = step("REVIEW");
  const final = step("FINAL");
  const requests = review ? reviewDetails(review.details).requests : [];
  const path = probabilityPath(d);
  return (
    <div className="ag-delib">
      <div className="ag-delib__pathrow">
        <span className="ag-delib__pathlabel" id={`delib-path-${d.id}`}>
          확률 흐름
        </span>
        <ol className="ag-delib__path num" aria-labelledby={`delib-path-${d.id}`}>
          {path.points.map((pt) => (
            <li key={pt.key}>
              {pt.label} <b>{pt.p == null ? "없음" : pt.p.toFixed(2)}</b>
            </li>
          ))}
        </ol>
        {final?.copiedFromDraft ? (
          <span className="ag-delib__change">초안 그대로</span>
        ) : path.change != null ? (
          <span className="ag-delib__change num">초안보다 {formatSignedP(path.change)}</span>
        ) : null}
      </div>
      <ol className="ag-delib__steps" aria-label="협의 단계">
        <DelibStep name="초안" kind="ai">
          {draft ? <MessageCard m={draft} inChain selected={draft.id === selectedId} onSelect={onSelect} /> : <p className="source-note">초안 메시지를 찾지 못했습니다.</p>}
        </DelibStep>
        {review ? (
          <DelibStep name="검토" kind="ai">
            <MessageCard m={review} inChain draftP={draft?.probability ?? null} selected={review.id === selectedId} onSelect={onSelect} />
          </DelibStep>
        ) : null}
        {d.followUp ? (
          <DelibStep name="되묻기 결과" kind="fact">
            <FollowUpCard v={followUpView(d.followUp)} />
          </DelibStep>
        ) : requests.length > 0 ? (
          <DelibStep name="되묻기 결과" kind="fact">
            <p className="source-note">되묻기 결과가 없습니다 (요청: {requests.map(requestLabel).join(", ")}).</p>
          </DelibStep>
        ) : null}
        <DelibStep name="최종" kind="ai">
          {final ? (
            <MessageCard
              m={final}
              inChain
              selected={final.id === selectedId}
              onSelect={onSelect}
              note={final.copiedFromDraft ? "검토가 반박하지 않아 초안을 그대로 최종으로 삼았습니다." : null}
            />
          ) : (
            <p className="ag-delib__closed">최종 없음. 협의가 닫혔습니다(엔진은 쓰지 않습니다). 검토나 최종 단계가 실패하면 최종 의견을 만들지 않습니다.</p>
          )}
        </DelibStep>
      </ol>
      {d.oneShot ? <OneShotNote m={d.oneShot} selected={d.oneShot.id === selectedId} onSelect={onSelect} /> : null}
    </div>
  );
}

function DelibStep({ name, kind, children }: { name: string; kind: "ai" | "fact"; children: ReactNode }) {
  return (
    <li className={`ag-delib__step ag-delib__step--${kind}`}>
      <span className="ag-delib__name">
        {name}
        <span className="sr-only">{kind === "ai" ? " (AI 판단)" : " (사실)"}</span>
      </span>
      <div className="ag-delib__body">{children}</div>
    </li>
  );
}

function ReviewFields({ r, p, draftP }: { r: ReturnType<typeof reviewDetails>; p: number; draftP: number | null }) {
  return (
    <dl className="ag-review">
      <div>
        <dt>반박 코드</dt>
        <dd>
          {r.challenges.length === 0 ? (
            <span className="muted">반박 없음</span>
          ) : (
            r.challenges.map((c) => (
              <span key={c} className="ag-code">
                {challengeLabel(c)}
              </span>
            ))
          )}
        </dd>
      </div>
      <div>
        <dt>되묻기 요청</dt>
        <dd>
          {r.requests.length === 0 ? (
            <span className="muted">없음</span>
          ) : (
            r.requests.map((q) => (
              <span key={q} className="ag-code">
                {requestLabel(q)}
              </span>
            ))
          )}
        </dd>
      </div>
      <div>
        <dt>확률 조정</dt>
        <dd className="num">
          <b>{formatSignedP(r.adjustment)}</b>
          {draftP != null ? (
            <span className="muted">
              {" "}
              초안 {draftP.toFixed(2)} → 제안 {p.toFixed(2)}
            </span>
          ) : null}
        </dd>
      </div>
    </dl>
  );
}

function FollowUpCard({ v }: { v: FollowUpView }) {
  return (
    <div className="ag-card ag-card--fact">
      <div className="ag-card__head">
        <span className="ag-card__what">{v.title}</span>
        <span className="ag-card__meta">
          <span>{v.status}</span>
          <span>코드가 가져온 값</span>
        </span>
      </div>
      {v.rows.length > 0 ? (
        <dl className="ag-facts">
          {v.rows.map((r) => (
            <div key={r.label} className={r.ai ? "is-ai" : undefined}>
              <dt>
                {r.label}
                {r.ai ? <span className="ag-facts__ai"> AI 판단</span> : null}
              </dt>
              <dd className="num">{r.value}</dd>
            </div>
          ))}
        </dl>
      ) : null}
      {v.skipped.length > 0 ? <p className="ag-card__meta">되묻기는 협의당 한 번이라 돌리지 않은 요청: {v.skipped.join(", ")}</p> : null}
    </div>
  );
}

function OneShotNote({ m, selected, onSelect }: { m: AgentMessage; selected: boolean; onSelect: (id: string) => void }) {
  const l = messageLabel(m.label);
  return (
    <div className={`ag-delib__oneshot${selected ? " is-selected" : ""}`}>
      <span className="ag-delib__oneshot-title">같은 사건의 한 번짜리 의견(엔진이 쓰는 것)</span>
      <Badge text={l.text} tone={l.tone} p={m.probability} withheld={m.withheld} />
      <ModelLine modelId={m.modelId} promptVersion={m.promptVersion} />
      {selected ? (
        <span className="ag-card__here">고른 메시지</span>
      ) : (
        <button type="button" className="ag-card__go" onClick={() => onSelect(m.id)}>
          이 메시지의 흐름
        </button>
      )}
    </div>
  );
}

function ModelLine({ modelId, promptVersion }: { modelId: string; promptVersion: string }) {
  return (
    <span className="ag-model">
      <span className="id">{modelId}</span>
      <span className="id">{promptVersion}</span>
    </span>
  );
}

// ---------- 적중률 ----------

function AccuracySection({ a, loadedAt }: { a: AgentAccuracy; loadedAt: Date | null }) {
  const updated = loadedAt ? `${formatClock(loadedAt)} 불러옴` : undefined;
  return (
    <>
      <Panel title="에이전트별 적중률" meta={updated}>
        <AccuracyTable rows={a.rows} baseline={a.moodBaseline} />
      </Panel>
      <Panel title="판정 경로와 의견 경로" meta={a.comparisonSince ? `${formatShortDateTime(a.comparisonSince)}부터 (첫 opinion-v1 의견)` : undefined}>
        {a.comparisonSince == null ? (
          <Empty title="아직 비교할 의견이 없습니다">첫 매매 의견(opinion-v1)이 저장된 날부터 두 경로를 같은 기간으로 비교합니다.</Empty>
        ) : (
          <div className="ag-compare">
            <section aria-labelledby="ag-indep">
              <h3 id="ag-indep" className="ag-h3">
                독립 표본 · 5거래일
              </h3>
              <IndependentTable a={a} />
            </section>
            <section aria-labelledby="ag-same">
              <h3 id="ag-same" className="ag-h3">
                같은 사건 · 묶음 첫 기사의 판정 × 그 의견
              </h3>
              <SameEventTable cells={a.sameEvent} />
            </section>
          </div>
        )}
        {a.notes.length > 0 ? (
          <ul className="ag-notes">
            {a.notes.map((n) => (
              <li key={n}>{n}</li>
            ))}
          </ul>
        ) : null}
      </Panel>
      <Panel title="협의: 초안 vs 최종" meta="같은 협의의 초안과 최종을 짝으로 · 5거래일">
        <DeliberationSection c={a.deliberation ?? null} />
      </Panel>
    </>
  );
}

function DeliberationSection({ c }: { c: DeliberationComparison | null }) {
  if (!c || isDeliberationEmpty(c)) {
    return (
      <>
        <Empty title="아직 채점된 협의가 없습니다">초안과 최종이 모두 5거래일 지나 채점되어야 첫 짝이 나옵니다. 최종 없이 닫힌 협의는 짝이 없습니다.</Empty>
        {c ? <Notes notes={c.notes} /> : null}
      </>
    );
  }
  const groups = groupPairRows(c.rows);
  const r = c.review;
  return (
    <>
      <div className="table-wrap">
        <table className="table ag-pairs">
          <thead>
            <tr>
              <th scope="col">묶음</th>
              <th scope="col" className="r">
                짝
              </th>
              <th scope="col" className="r">
                초안 적중률
              </th>
              <th scope="col" className="r">
                최종 적중률
              </th>
              <th scope="col" className="r">
                최종이 나았던 비율
              </th>
              <th scope="col" className="r">
                나빠진 수
              </th>
            </tr>
          </thead>
          {groups.map((g) => (
            <tbody key={g.group}>
              {g.group !== "all" ? (
                <tr className="ag-pairs__group">
                  <th scope="colgroup" colSpan={6}>
                    {g.title}
                  </th>
                </tr>
              ) : null}
              {g.rows.map((row) => (
                <tr key={`${row.group}-${row.key}`} className={row.n === 0 ? "is-quiet" : undefined}>
                  <th scope="row" className="ag-rowhead">
                    {pairRowLabel(row)}
                  </th>
                  <td className="r num">{row.n}</td>
                  <td className="r num">
                    {formatRatio(row.draftHitRate)} <span className="muted">{formatHits(row.draftHits, row.n)}</span>
                  </td>
                  <td className="r num">
                    <span className="ag-strong">{formatRatio(row.finalHitRate)}</span> <span className="muted">{formatHits(row.finalHits, row.n)}</span>
                  </td>
                  <td className="r num">
                    {formatRatio(row.finalBetterRate)} <span className="muted">{formatHits(row.finalBetter, row.n)}</span>
                  </td>
                  <td className={`r num${row.finalWorse > 0 ? "" : " muted"}`}>{row.finalWorse}</td>
                </tr>
              ))}
            </tbody>
          ))}
        </table>
      </div>
      <p className="ag-baseline">
        <span className="ag-baseline__title">검토 에이전트 적중</span>
        <span className="num">
          반박이 맞은 비율 {formatRatio(r.challengeRightRate)} <span className="muted">({formatHits(r.challengeRight, r.challengedN)})</span>
        </span>
        <span className="num">
          반박 없음이 맞은 비율 {formatRatio(r.noChallengeRightRate)} <span className="muted">({formatHits(r.noChallengeRight, r.unchallengedN)})</span>
        </span>
        <span className="muted">반박이 맞음: 반박한 협의에서 초안이 틀렸다. 반박 없음이 맞음: 반박하지 않은 협의에서 초안이 맞았다.</span>
      </p>
      <p className="source-note ag-note">
        짝은 같은 협의의 초안과 최종이 모두 5거래일 초과수익으로 채점된 것만 셉니다(늦음 제외). 최종이 나았던 비율은 최종은 맞고 초안은 틀린 짝 / 짝, 나빠진 수는 초안은 맞고 최종은 틀린 짝입니다.
      </p>
      <Notes notes={c.notes} />
    </>
  );
}

function Notes({ notes }: { notes: string[] }) {
  if (notes.length === 0) return null;
  return (
    <ul className="ag-notes">
      {notes.map((n) => (
        <li key={n}>{n}</li>
      ))}
    </ul>
  );
}

function AccuracyTable({ rows, baseline }: { rows: AgentAccuracyRow[]; baseline: MoodBaseline[] }) {
  if (rows.length === 0) {
    return <Empty title="집계된 값이 없습니다">분위기는 그 매매일이 끝나야, 공시 판정은 1거래일, 매매 의견은 5거래일이 지나야 첫 값이 나옵니다.</Empty>;
  }
  const sorted = [...rows].sort((x, y) => AGENT_ORDER.indexOf(x.agent) - AGENT_ORDER.indexOf(y.agent) || x.horizonDays - y.horizonDays);
  const base = baseline.filter((b) => b.days > 0);
  return (
    <>
      <div className="table-wrap">
        <table className="table">
          <thead>
            <tr>
              <th scope="col">에이전트</th>
              <th scope="col">변형</th>
              <th scope="col">모델 · 프롬프트</th>
              <th scope="col" className="r">
                지평
              </th>
              <th scope="col" className="r">
                평가
              </th>
              <th scope="col" className="r">
                적중
              </th>
              <th scope="col" className="r">
                적중률
              </th>
              <th scope="col" className="r">
                판단 보류
              </th>
              <th scope="col" className="r">
                늦음
              </th>
              <th scope="col" className="r">
                초과수익 평균
              </th>
            </tr>
          </thead>
          <tbody>
            {sorted.map((r) => (
              <tr key={`${r.agent}-${r.variant}-${r.modelId}-${r.promptVersion}-${r.horizonDays}`} className={r.judged === 0 ? "is-quiet" : undefined}>
                <th scope="row" className="ag-rowhead">
                  {AGENT_LABEL[r.agent] ?? r.agent}
                </th>
                <td>{VARIANT_LABEL[r.variant] ?? r.variant}</td>
                <td>
                  <ModelLine modelId={r.modelId} promptVersion={r.promptVersion} />
                </td>
                <td className="r num">{r.horizonDays}거래일</td>
                <td className="r num">{r.judged}</td>
                <td className="r num">{r.hits}</td>
                <td className="r num ag-strong">{formatRatio(r.hitRate)}</td>
                <td className="r num muted">{r.withheld}</td>
                <td className="r num muted">{r.late}</td>
                <td className="r num">{r.agent === "MARKET_MOOD" ? <span className="muted" title="분위기는 초과수익이 아니라 그 매매일 지수 방향으로 채점합니다">—</span> : formatExcess(r.meanExcess)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {base.length > 0 ? (
        <p className="ag-baseline">
          <span className="ag-baseline__title">분위기 기준선 "늘 위험 선호"</span>
          {base.map((b) => (
            <span key={b.market} className="num">
              {MARKET_LABEL[b.market] ?? b.market} {formatRatio(b.upRate)} ({b.upDays}/{b.days}일 상승)
            </span>
          ))}
          <span className="muted">분위기 적중률이 이 값보다 높아야 매일 위험 선호라고 말하는 것보다 낫습니다.</span>
        </p>
      ) : null}
      <p className="source-note ag-note">
        판단 보류·알 수 없음과 늦은 메시지는 적중률에서 빼고 수만 셉니다. 공시 판정·매매 의견은 거래소 지수 대비 초과수익으로, 분위기는 그 매매일 지수 방향(중립 ±0.5%)으로 채점합니다. 분위기는 합친 상태, 분위기 점수만, LLM만을 따로 채점합니다.
      </p>
    </>
  );
}

const PATH_LABEL: Record<string, string> = { judgment: "판정 경로", opinion: "의견 경로" };

function IndependentTable({ a }: { a: AgentAccuracy }) {
  if (a.independent.length === 0) return <Empty title="표본이 없습니다" />;
  return (
    <div className="table-wrap">
      <table className="table">
        <thead>
          <tr>
            <th scope="col">경로 · 방향</th>
            <th scope="col" className="r">
              건수
            </th>
            <th scope="col" className="r">
              적중률
            </th>
            <th scope="col" className="r">
              초과수익 평균
            </th>
            <th scope="col" className="r">
              비용 뺀 평균
            </th>
            <th scope="col" className="r">
              95% 하한
            </th>
            <th scope="col" className="r">
              종목 · 날짜
            </th>
          </tr>
        </thead>
        <tbody>
          {a.independent.map((p) => {
            const l = messageLabel(p.label);
            return (
              <tr key={`${p.path}-${p.label}`} className={p.n === 0 ? "is-quiet" : undefined}>
                <th scope="row" className="ag-rowhead">
                  {PATH_LABEL[p.path] ?? p.path} <span className={l.tone === "up" ? "up" : l.tone === "down" ? "down" : undefined}>{l.text}</span>
                </th>
                <td className="r num">{p.n}</td>
                <td className="r num ag-strong">{formatRatio(p.hitRate)}</td>
                <td className="r num">{formatExcess(p.meanExcess)}</td>
                <td className="r num">{formatExcess(p.meanNetExcess)}</td>
                <td className={`r num${p.ci95LowerNetExcess != null && p.ci95LowerNetExcess > 0 ? " ag-strong" : ""}`}>{formatExcess(p.ci95LowerNetExcess)}</td>
                <td className="r num muted">
                  {p.symbols} · {p.days}
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
      <p className="source-note ag-note">판정 표본: 주 판정자의 매매 가능 판정, 확률 0.8 이상. 의견 표본: 확률 0.8 이상, 판단 보류·늦음 아님. 95% 하한이 0보다 커야 비용을 빼고도 남는다고 말할 수 있습니다.</p>
    </div>
  );
}

const SAME_ROWS = ["positive", "negative", "neutral", "withheld", "none"];
const SAME_COLS = ["buy", "sell", "hold"];

function SameEventTable({ cells }: { cells: SameEventCell[] }) {
  if (cells.length === 0) return <Empty title="짝이 없습니다" />;
  const at = (j: string, o: string) => cells.find((c) => c.judgment === j && c.opinion === o);
  const rows = SAME_ROWS.filter((j) => SAME_COLS.some((o) => (at(j, o)?.pairs ?? 0) > 0));
  const total = (pick: (c: SameEventCell) => number) => cells.reduce((s, c) => s + pick(c), 0);
  return (
    <div className="table-wrap">
      <table className="table ag-cross">
        <thead>
          <tr>
            <th scope="col">판정 \ 의견</th>
            {SAME_COLS.map((o) => (
              <th key={o} scope="col" className="r">
                {messageLabel(o).text}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.map((j) => (
            <tr key={j}>
              <th scope="row" className="ag-rowhead">
                {JUDGMENT_CELL_LABEL[j] ?? j}
              </th>
              {SAME_COLS.map((o) => {
                const c = at(j, o);
                if (!c || c.pairs === 0) {
                  return (
                    <td key={o} className="r num muted">
                      0
                    </td>
                  );
                }
                return (
                  <td key={o} className="r num">
                    <span className="ag-strong">{c.pairs}쌍</span>
                    <span className="ag-cross__hits">
                      판정 {formatHits(c.judgmentHits, c.judgmentScored)} · 의견 {formatHits(c.opinionHits, c.opinionScored)}
                    </span>
                  </td>
                );
              })}
            </tr>
          ))}
        </tbody>
      </table>
      <p className="source-note ag-note num">
        짝 위의 적중: 판정 {formatHits(total((c) => c.judgmentHits), total((c) => c.judgmentScored))} ({formatRatio(ratio(total((c) => c.judgmentHits), total((c) => c.judgmentScored)))}) · 의견{" "}
        {formatHits(total((c) => c.opinionHits), total((c) => c.opinionScored))} ({formatRatio(ratio(total((c) => c.opinionHits), total((c) => c.opinionScored)))}). 칸마다 적중/채점한 수.
      </p>
    </div>
  );
}

const ratio = (hits: number, n: number): number | null => (n === 0 ? null : hits / n);
