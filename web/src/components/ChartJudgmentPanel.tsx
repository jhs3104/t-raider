import { api } from "../api/client";
import type { ChartJudgment, ChartJudgments } from "../api/types";
import { createdNotice, directionText, directionTone, requestBlockedReason } from "../lib/chartJudgment";
import { formatPrice, formatShortDateTime } from "../lib/format";
import { useAction, useApi } from "../lib/useApi";
import { Empty, Panel } from "./ui";
import { useState } from "react";

/**
 * 차트 판정(AI 의견). 위 차트의 선은 계산한 사실이고, 여기는 모델이 그 숫자를 해석한 의견이다.
 * 점선 틀과 "AI 의견" 표시로 계산값과 눈에 띄게 나눈다.
 */
export function ChartJudgmentPanel({ symbol, market, sample, hasCandles }: { symbol: string; market: "KR" | "US"; sample: boolean; hasCandles: boolean }) {
  const data = useApi<ChartJudgments>(
    () => api.chartJudgments(symbol),
    () => ({ enabled: false, modelId: null, judgments: [] }),
    [symbol],
  );
  const action = useAction();
  const [notice, setNotice] = useState<string | null>(null);
  const d = data.data;
  const blocked = requestBlockedReason(d?.enabled ?? false, sample || data.sample, hasCandles);

  const request = () => {
    setNotice(null);
    void action
      .run(async () => {
        const r = await api.judgeChart(symbol);
        setNotice(createdNotice(r.created, r.judgment.asOfBar));
        data.reload();
      })
      .then(() => undefined);
  };

  return (
    <Panel
      title="차트 판정 (AI)"
      className="ai-panel"
      meta={d?.modelId ? `AI 의견 · ${d.modelId}` : "AI 의견"}
      aside={
        <button type="button" className="btn btn--primary" disabled={blocked != null || action.busy} onClick={request} aria-describedby="chart-judge-hint">
          {action.busy ? "해석하는 중…" : "차트 해석 요청"}
        </button>
      }
    >
      <p className="ai-note" id="chart-judge-hint">
        {blocked ?? "AI 의견입니다. 위 차트의 지지·저항선과 추세선은 계산한 사실이고, 여기는 그 숫자를 모델이 해석한 앞으로 5거래일의 방향입니다. 매매에는 쓰이지 않습니다."}
      </p>
      {action.busy ? (
        <p className="source-note" role="status">
          모델이 답하는 중입니다. 최대 1분쯤 걸립니다.
        </p>
      ) : null}
      {action.error ? (
        <p className="flag" role="alert">
          {action.error}
        </p>
      ) : null}
      {notice ? (
        <p className="source-note" role="status">
          {notice}
        </p>
      ) : null}
      {d && d.judgments.length === 0 ? (
        d.enabled ? (
          <Empty title="이 종목의 차트 판정이 없습니다">장이 끝난 뒤 관심·보유 종목은 자동으로 판정하고, 다른 종목은 위 단추로 요청합니다.</Empty>
        ) : (
          <Empty title="차트 판정을 쓰지 않는 상태입니다">모델이 설정되지 않아 판정이 만들어지지 않습니다. 설정하면 이 자리에 기록이 쌓입니다.</Empty>
        )
      ) : (
        <ul className="ai-list">
          {(d?.judgments ?? []).map((j) => (
            <JudgmentItem key={j.id} j={j} market={market} />
          ))}
        </ul>
      )}
    </Panel>
  );
}

function JudgmentItem({ j, market }: { j: ChartJudgment; market: "KR" | "US" }) {
  const tone = directionTone(j.direction, j.withheld);
  const cls = j.withheld ? "verdict--withheld" : `verdict--${tone}`;
  const p = j.probability.toFixed(2);
  return (
    <li className="ai-item">
      <div className="ai-item__head">
        <span className={`verdict ${cls}`}>
          <span>{directionText(j.direction, j.withheld)}</span>
          <span className="sr-only">, 확률</span>
          <span className="verdict__p num">{p}</span>
        </span>
        <span className="ai-item__meta">
          <span className="id">{j.modelId}</span> · <span className="id">{j.promptVersion}</span>
        </span>
        <span className="ai-item__meta num">
          {j.asOfBar} 봉 기준 · {formatShortDateTime(j.judgedAt)} 판정
        </span>
      </div>
      {j.withheld ? <p className="ai-item__withheld">확률이 기준값보다 낮아 방향을 확정하지 않았습니다 (모델 의견: {j.directionLabel})</p> : null}
      {j.reasons.length > 0 ? (
        <ul className="ai-item__reasons">
          {j.reasons.map((r, i) => (
            <li key={i}>{r}</li>
          ))}
        </ul>
      ) : null}
      {j.keyLevel != null ? <p className="ai-item__key num">핵심 가격 {formatPrice(j.keyLevel, market)}</p> : null}
    </li>
  );
}
