import { useState } from "react";
import { api } from "../api/client";
import { sampleGlobalIndicators, sampleHeatmap } from "../api/sample";
import type { HeatmapIndexId, IndicatorGroup } from "../api/types";
import { Heatmap, HeatmapLegend } from "../components/Heatmap";
import { IndicatorCard } from "../components/IndicatorCard";
import { Empty, ErrorBox, PageHead, SampleBadge, Segmented, Skeleton } from "../components/ui";
import { formatDateTime } from "../lib/format";
import { useApi, useNow } from "../lib/useApi";
import { combineDisconnected } from "../lib/apiState";

/**
 * 글로벌 지표: 서버가 토스·FRED·업비트에서 받은 값을 묶음별 카드로 직접 그린다(설계 11절).
 * 묶음과 카드 순서는 서버가 준 그대로다(미국 위험 신호 → 금리 · 환율 → 국내 지수 → 원자재 · 코인). 60초마다 다시 읽는다.
 */
export function GlobalIndicators() {
  const now = useNow();
  const board = useApi(() => api.globalIndicators(), () => sampleGlobalIndicators(), [], 60_000);
  const data = board.data;

  return (
    <>
      <PageHead
        title="글로벌 지표"
        asOf={board.loadedAt}
        asOfLabel="갱신"
        sample={board.sample}
        disconnected={combineDisconnected([board])}
        loading={board.loading}
        onRefresh={board.reload}
      />
      {board.error ? <ErrorBox message={board.error} onRetry={board.reload} /> : null}
      {data ? data.groups.map((g) => <Group key={g.id} group={g} now={now} />) : board.loading ? <BoardSkeleton /> : null}
      <HeatmapSection />
      <p className="source-note">
        출처: 토스증권(코스피·코스닥, 한국 국채, 원/달러 환율, 미국 ETF), FRED(VIX와 미 국채 금리, 전 거래일 종가), 업비트(비트코인·이더리움 원화
        시세). 나스닥100·반도체·달러·금·유가는 ETF 가격으로 대신하며, 카드에 그 ETF를 적었습니다. 카드 오른쪽 위 시각은 그 값의 시각이고, 카드
        아래 "추세"는 추세선이 덮는 기간입니다(지표마다 다릅니다). 60초마다 다시 읽습니다. 등락 색은 빨강 상승 · 파랑 하락입니다.
      </p>
    </>
  );
}

function Group({ group, now }: { group: IndicatorGroup; now: Date }) {
  const id = `ind-group-${group.id}`;
  return (
    <section className="ind-group" aria-labelledby={id}>
      <h2 className="group-label" id={id}>
        {group.label}
      </h2>
      <div className="ind-grid">
        {group.indicators.map((it) => (
          <IndicatorCard key={it.id} indicator={it} now={now} />
        ))}
      </div>
    </section>
  );
}

function BoardSkeleton() {
  return (
    <div className="ind-grid" aria-busy="true" aria-label="글로벌 지표를 불러오는 중">
      {Array.from({ length: 8 }, (_, i) => (
        <Skeleton key={i} height={132} />
      ))}
    </div>
  );
}

const HEATMAP_TABS: { value: HeatmapIndexId; label: string; market: "KR" | "US" }[] = [
  { value: "sp500", label: "S&P500", market: "US" },
  { value: "kospi200", label: "코스피200", market: "KR" },
];
/** 나스닥100: 구성 종목은 한투 마스터에서 오지만 비중 출처를 확인하지 못해 히트맵 탭은 막아 둔다(ADR-0015). 값은 쓰지 않는 자리표시다. */
const NASDAQ_OFF = "nasdaq100-unverified" as const;

/** 지수 히트맵: 칸 넓이는 지수 비중, 색은 전일 대비 등락률(±3%에서 가장 진함). 60초마다 다시 읽는다. */
function HeatmapSection() {
  const [index, setIndex] = useState<HeatmapIndexId>("sp500");
  const tab = HEATMAP_TABS.find((t) => t.value === index)!;
  const map = useApi(() => api.heatmap(index), () => sampleHeatmap(index), [index], 60_000);
  const data = map.data;
  const anyRate = data?.sectors.some((s) => s.items.some((i) => i.changeRate != null)) ?? false;
  const live = data?.sessionStatus === "OPEN" || data?.sessionStatus === "DAY_MARKET";

  return (
    <section className="ind-group heatmap-section" aria-labelledby="heatmap-title">
      <div className="heatmap-head">
        <h2 className="group-label" id="heatmap-title">
          지수 히트맵
        </h2>
        <Segmented label="히트맵 지수" options={[
            HEATMAP_TABS[0]!,
            { value: NASDAQ_OFF, label: "나스닥100", disabled: true, title: "구성 종목은 한투에서 받지만 비중 출처 미확인" },
            HEATMAP_TABS[1]!,
          ].map(({ value, label, ...rest }) => ({ value, label, disabled: "disabled" in rest ? rest.disabled : false, title: "title" in rest ? rest.title : undefined }))}
          value={index}
          onChange={(v) => v !== NASDAQ_OFF && setIndex(v as HeatmapIndexId)}
        />
        <span className="hm-off-note">나스닥100 · 구성 종목은 한투에서 받지만 비중 출처를 확인하지 못해 히트맵은 없음</span>
        {map.sample ? <SampleBadge /> : null}
        {data && anyRate && !live ? <span className="hm-closed">마감 기준</span> : null}
      </div>
      {map.error ? <ErrorBox message={map.error} onRetry={map.reload} /> : null}
      {data ? (
        data.sectors.length > 0 ? (
          <>
            <Heatmap data={data} market={tab.market} />
            <div className="heatmap-foot">
              <HeatmapLegend />
              <p className="source-note">
                {data.source}
                {data.asOf ? ` · ${formatDateTime(data.asOf)} 기준` : ""} · {data.sessionLabel}
                {anyRate ? "" : " · 토스 키가 없어 등락률을 받지 못했습니다(회색)"}
              </p>
            </div>
          </>
        ) : (
          <Empty title="구성 종목이 아직 없습니다">앱을 처음 띄운 직후이거나 번들 시드가 비어 있습니다. 잠시 뒤 다시 확인하세요.</Empty>
        )
      ) : map.loading ? (
        <Skeleton height={420} />
      ) : null}
    </section>
  );
}
