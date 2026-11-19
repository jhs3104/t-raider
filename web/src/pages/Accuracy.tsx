import { useState } from "react";
import { api } from "../api/client";
import { sampleAccuracy } from "../api/sample";
import type { AccuracyRow, ChartAccuracyRow, Horizon } from "../api/types";
import { Empty, ErrorBox, PageHead, Panel, Segmented, Skeleton, Toggle } from "../components/ui";
import { cssPercent, formatClock, formatRatio } from "../lib/format";
import { useApi } from "../lib/useApi";
import { combineDisconnected } from "../lib/apiState";

const MARKET_LABEL: Record<string, string> = { KR: "국내 (코스피 대비)", US: "미국 (나스닥 대비)" };

export function Accuracy() {
  const [horizon, setHorizon] = useState<Horizon>(1);
  const [includeLate, setIncludeLate] = useState(false);
  const [actionableOnly, setActionableOnly] = useState(false);
  const acc = useApi(() => api.accuracy(horizon, includeLate), () => sampleAccuracy(horizon, includeLate), [horizon, includeLate], 10 * 60_000);
  const d = acc.data;
  const updated = acc.loadedAt ? `${formatClock(acc.loadedAt)} 불러옴` : undefined;

  return (
    <>
      <PageHead title="적중률" asOf={acc.loadedAt} asOfLabel="불러옴" sample={acc.sample} disconnected={combineDisconnected([acc])} loading={acc.loading} onRefresh={acc.reload}>
        <Segmented
          label="평가 기간"
          options={[
            { value: 1, label: "1거래일 뒤" },
            { value: 5, label: "5거래일 뒤" },
          ]}
          value={horizon}
          onChange={setHorizon}
        />
        <Toggle label="늦은 판정 포함" checked={includeLate} onChange={setIncludeLate} />
        <Toggle label="매매 가능 판정만" checked={actionableOnly} onChange={setActionableOnly} />
      </PageHead>
      {acc.error ? <ErrorBox message={acc.error} onRetry={acc.reload} /> : null}

      <p className="page-head__meta">
        지금 보는 값: 기사 발행 뒤 {horizon}거래일 종가 기준 · 늦은 판정 {includeLate ? "포함" : "제외"} · 소급 판정은 늘 제외
      </p>

      {acc.loading && !d ? (
        <Skeleton height={320} />
      ) : d ? (
        <>
          <div className="grid-2">
            <Panel title="모델별" meta={updated}>
              <RateTable rows={actionableOnly ? (d.actionableByModel ?? []) : d.byModel} keyLabel="판정 모델" keyClass="id" emptyText="아직 평가가 끝난 판정이 없습니다. 판정 뒤 1거래일이 지나야 첫 값이 나옵니다." />
              {actionableOnly ? <p className="source-note">매매 가능 판정만: 기준 가격이 나온 시각(시가 또는 종가)보다 판정이 먼저 끝난 것. 이 기준이 생기기 전의 판정은 빠집니다.</p> : null}
            </Panel>
            <Panel title="시장별" meta={updated}>
              <RateTable rows={d.byMarket} keyLabel="시장" label={(k) => MARKET_LABEL[k] ?? k} emptyText="아직 평가가 끝난 판정이 없습니다." />
            </Panel>
          </div>
          <Panel title="차트 판정" meta={updated}>
            <ChartRateTable rows={d.chartJudgment ?? []} />
          </Panel>
          <Panel title="확률 구간별 (보정)" meta={updated}>
            <Calibration rows={d.byProbabilityBucket} />
          </Panel>
          <Panel title="읽는 법">
            <dl className="defs">
              <dt>적중</dt>
              <dd>호재 판정 뒤 초과수익이 0보다 크거나, 악재 판정 뒤 0보다 작은 경우</dd>
              <dt>초과수익</dt>
              <dd>종목 수익률 − 같은 시장 지수 수익률 (국내는 코스피, 미국은 나스닥)</dd>
              <dt>기준 가격</dt>
              <dd>기사 발행 뒤 첫 거래 가격. 장이 닫혀 있을 때 나온 기사는 다음 시가</dd>
              <dt>늦은 판정</dt>
              <dd>발행 후 6시간이 지나서 한 판정. 위 단추로 넣거나 빼서 두 값을 비교</dd>
              <dt>차트 판정</dt>
              <dd>AI가 차트 선과 숫자를 보고 낸 5거래일 방향 의견. 위의 평가 기간과 상관없이 5거래일 뒤 초과수익(±1% 밖이어야 상승·하락 적중, 안이면 중립 적중)으로 따로 채점하며 기사 판정 통계에 섞지 않음</dd>
              <dt>소급</dt>
              <dd>운영 시작 전 기사를 거슬러 한 판정. 모델이 결과를 이미 알 수 있어 늘 뺌</dd>
            </dl>
          </Panel>
        </>
      ) : null}
    </>
  );
}

/** 차트 판정 적중률. 판단 보류는 적중률에서 빼고 수만 센다. 기사 판정 표와 섞지 않는다. */
function ChartRateTable({ rows }: { rows: ChartAccuracyRow[] }) {
  if (rows.length === 0) return <Empty title="집계된 값이 없습니다">차트 판정은 판정한 봉에서 5거래일이 지나야 첫 값이 나옵니다. 평가 기간 단추와 상관없습니다.</Empty>;
  return (
    <>
      <table className="table">
        <thead>
          <tr>
            <th scope="col">판정 모델</th>
            <th scope="col" className="r">
              평가한 판정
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
          </tr>
        </thead>
        <tbody>
          {rows.map((r) => (
            <tr key={r.key} className={r.judged === 0 ? "is-quiet" : undefined}>
              <td className="id">{r.key}</td>
              <td className="r num">{r.judged}</td>
              <td className="r num">{r.hits}</td>
              <td className="r num" style={{ fontWeight: 600 }}>
                {formatRatio(r.hitRate)}
              </td>
              <td className="r num muted">{r.withheld}</td>
            </tr>
          ))}
        </tbody>
      </table>
      <p className="source-note" style={{ marginTop: 8 }}>
        AI 의견의 5거래일 뒤 초과수익(종목 − 거래소 지수) 기준 · 판단 보류는 적중률에서 빼고 수만 셉니다
      </p>
    </>
  );
}

function RateTable({ rows, keyLabel, keyClass, label = (k) => k, emptyText }: { rows: AccuracyRow[]; keyLabel: string; keyClass?: string; label?: (k: string) => string; emptyText: string }) {
  if (rows.length === 0 || rows.every((r) => r.judged === 0)) return <Empty title="집계된 값이 없습니다">{emptyText}</Empty>;
  return (
    <table className="table">
      <thead>
        <tr>
          <th scope="col">{keyLabel}</th>
          <th scope="col" className="r">
            평가한 판정
          </th>
          <th scope="col" className="r">
            적중
          </th>
          <th scope="col" className="r">
            적중률
          </th>
        </tr>
      </thead>
      <tbody>
        {rows.map((r) => (
          <tr key={r.key} className={r.judged === 0 ? "is-quiet" : undefined}>
            <td className={keyClass}>{label(r.key)}</td>
            <td className="r num">{r.judged}</td>
            <td className="r num">{r.hits}</td>
            <td className="r num" style={{ fontWeight: 600 }}>
              {formatRatio(r.hitRate)}
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

/** 확률이 높을수록 실제로 더 잘 맞는지: 구간마다 적중률 막대와 그 구간의 가운데 확률(기대값) 눈금. */
function Calibration({ rows }: { rows: AccuracyRow[] }) {
  const any = rows.some((r) => r.judged > 0);
  return (
    <>
      <table className="table">
        <thead>
          <tr>
            <th scope="col">확률 구간</th>
            <th scope="col" className="r">
              평가한 판정
            </th>
            <th scope="col" className="r">
              적중
            </th>
            <th scope="col" className="r">
              적중률
            </th>
            <th scope="col" style={{ width: "40%" }}>
              적중률과 기대값
            </th>
          </tr>
        </thead>
        <tbody>
          {rows.map((r) => {
            const [lo, hi] = r.key.split("-").map(Number);
            const mid = lo != null && hi != null ? (lo + hi) / 2 : null;
            return (
              <tr key={r.key} className={r.judged === 0 ? "is-quiet" : undefined}>
                <td className="num">{r.key.replace("-", " ~ ")}</td>
                <td className="r num">{r.judged}</td>
                <td className="r num">{r.hits}</td>
                <td className="r num" style={{ fontWeight: 600 }}>
                  {formatRatio(r.hitRate)}
                </td>
                <td style={{ verticalAlign: "middle" }}>
                  <div className="calib" role="img" aria-label={r.hitRate == null ? "값 없음" : `적중률 ${formatRatio(r.hitRate)}, 기대 ${mid != null ? formatRatio(mid) : "—"}`}>
                    {r.hitRate != null ? <span className="calib__bar" style={{ width: cssPercent(r.hitRate) }} /> : null}
                    {mid != null ? <span className="calib__expect" style={{ left: cssPercent(mid) }} /> : null}
                  </div>
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
      <div className="legend" style={{ marginTop: 10 }}>
        <span>
          <i className="legend__swatch" style={{ background: "var(--text-2)" }} />
          실제 적중률
        </span>
        <span>
          <i className="legend__swatch" style={{ background: "var(--accent)", width: 2, height: 10, verticalAlign: -1 }} />
          구간 가운데 확률(잘 보정된 모델이면 막대 끝이 이 눈금 근처)
        </span>
        {!any ? <span>아직 평가가 끝난 판정이 없어 막대가 비어 있습니다.</span> : null}
      </div>
    </>
  );
}
