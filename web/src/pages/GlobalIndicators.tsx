import { useState } from "react";
import { TradingViewWidget } from "../components/TradingViewWidget";
import { Empty, PageHead, Panel } from "../components/ui";
import { formatClock } from "../lib/format";

interface Indicator {
  label: string;
  /** 트레이딩뷰 심볼. */
  symbol: string;
  /** 원래 지표를 위젯이 내주지 않아 대신 쓰는 경우의 설명. */
  note?: string;
  /** 일별 자료(FRED)는 하루 범위로는 선이 없어서 한 달로 본다. */
  range?: "1D" | "1M";
}

/**
 * 시안 순서 그대로: 미국 위험 신호 → 금리·달러 → 원자재·코인 (설계 11절).
 * 나스닥100 선물(NQ1!), SOX, VIX, 미 국채 금리(US10Y·US02Y), DXY는 트레이딩뷰가 위젯에 내주지 않는다
 * ("이 심볼은 트레이딩뷰에서만 쓸 수 있습니다"). 위젯으로 볼 수 있는 가장 가까운 것으로 바꾸고 카드에 적는다.
 */
const GROUPS: { title: string; items: Indicator[] }[] = [
  {
    title: "미국 위험 신호",
    items: [
      { label: "나스닥100", symbol: "OANDA:NAS100USD", note: "선물(NQ1!) 대신 지수 CFD" },
      { label: "반도체 (SOXX)", symbol: "NASDAQ:SOXX", note: "SOX 지수 대신 반도체 ETF" },
      { label: "VIX 변동성", symbol: "CAPITALCOM:VIX", note: "VIX 지수 대신 CFD" },
    ],
  },
  {
    title: "금리 · 달러",
    items: [
      { label: "미 10년물 금리", symbol: "FRED:DGS10", note: "FRED 일별 · 한 달 추세", range: "1M" },
      { label: "미 2년물 금리", symbol: "FRED:DGS2", note: "FRED 일별 · 한 달 추세", range: "1M" },
      { label: "달러 인덱스", symbol: "CAPITALCOM:DXY", note: "DXY 대신 CFD" },
      { label: "원/달러 환율", symbol: "FX_IDC:USDKRW" },
    ],
  },
  {
    title: "원자재 · 코인",
    items: [
      { label: "금", symbol: "TVC:GOLD" },
      { label: "WTI 유가", symbol: "TVC:USOIL" },
      { label: "비트코인", symbol: "BITSTAMP:BTCUSD" },
      { label: "이더리움", symbol: "BITSTAMP:ETHUSD" },
    ],
  },
];

const MINI_SCRIPT = "embed-widget-mini-symbol-overview.js";
const HEATMAP_SCRIPT = "embed-widget-stock-heatmap.js";

function miniConfig(it: Indicator) {
  return {
    symbol: it.symbol,
    width: "100%",
    height: "100%",
    locale: "kr",
    dateRange: it.range ?? "1D",
    colorTheme: "dark",
    isTransparent: true,
    autosize: true,
    largeChartUrl: "",
    noTimeScale: true,
    chartOnly: false,
    // 추세선은 이 앱 색 규칙대로: 오르면 빨강, 내리면 파랑.
    growingTrendLineColor: "rgba(242, 96, 107, 1)",
    fallingTrendLineColor: "rgba(91, 141, 255, 1)",
    underLineColor: "rgba(207, 208, 204, 0.06)",
    underLineBottomColor: "rgba(207, 208, 204, 0)",
  };
}

const HEATMAP_CONFIG = {
  exchanges: [],
  dataSource: "SPX500",
  grouping: "sector",
  blockSize: "market_cap_basic",
  blockColor: "change",
  locale: "kr",
  symbolUrl: "",
  colorTheme: "dark",
  hasTopBar: false,
  isDataSetEnabled: false,
  isZoomEnabled: true,
  hasSymbolTooltip: true,
  isMonoSize: false,
  width: "100%",
  height: "100%",
};

type HeatmapTab = "sp500" | "nasdaq100" | "kospi200";
const TABS: { value: HeatmapTab; label: string }[] = [
  { value: "sp500", label: "S&P500" },
  { value: "nasdaq100", label: "나스닥100" },
  { value: "kospi200", label: "코스피200" },
];

export function GlobalIndicators() {
  const [openedAt] = useState(() => new Date());
  const [tab, setTab] = useState<HeatmapTab>("sp500");

  return (
    <>
      <PageHead title="글로벌 지표" asOf={openedAt} asOfLabel="화면 엶">
        <span className="warn-note">위젯 안 등락 숫자 · 히트맵 색은 트레이딩뷰 기본(초록 상승 · 빨강 하락)</span>
      </PageHead>

      {GROUPS.map((g) => (
        <section key={g.title} aria-label={g.title}>
          <h2 className="group-label">{g.title}</h2>
          <div className="mini-grid" style={{ marginTop: 10 }}>
            {g.items.map((it) => (
              <article key={it.symbol} className="mini">
                <div className="mini__head">
                  <span>{it.label}</span>
                  <span className="mini__sym id">{it.symbol}</span>
                </div>
                <p className="mini__note" title={it.note}>
                  {it.note ?? "트레이딩뷰 · 하루 추세"}
                </p>
                <div className="mini__widget">
                  <TradingViewWidget script={MINI_SCRIPT} config={miniConfig(it)} title={`${it.label} 미니 차트 (트레이딩뷰)`} />
                </div>
              </article>
            ))}
          </div>
        </section>
      ))}

      <Panel title="히트맵" meta="크기 = 시가총액, 색 = 오늘 등락률" aside={<span className="warn-note">이 히트맵의 빨강은 하락, 초록은 상승 (이 앱과 반대)</span>}>
        <div role="tablist" aria-label="히트맵 지수" className="chips" style={{ marginBottom: 10 }}>
          {TABS.map((t) => (
            <button
              key={t.value}
              type="button"
              role="tab"
              id={`hm-tab-${t.value}`}
              aria-controls="hm-panel"
              aria-selected={tab === t.value}
              className="chip-btn"
              onClick={() => setTab(t.value)}
            >
              {t.label}
            </button>
          ))}
        </div>
        <div id="hm-panel" role="tabpanel" aria-labelledby={`hm-tab-${tab}`}>
          {tab === "sp500" ? (
            <div className="heatmap">
              <TradingViewWidget script={HEATMAP_SCRIPT} config={HEATMAP_CONFIG} title="S&P500 히트맵 (트레이딩뷰)" />
            </div>
          ) : (
            <Empty title={`${tab === "nasdaq100" ? "나스닥100" : "코스피200"} 히트맵은 아직 없습니다`}>
              이 히트맵은 트레이딩뷰 위젯 대신 수집 중인 구성 종목 시세로 직접 그리고, 오늘 호재/악재 판정이 있는 종목에 표시를 붙일 예정입니다. 그 시세를 내주는 API가 생기면 채웁니다.
            </Empty>
          )}
        </div>
      </Panel>

      <p className="source-note">
        출처: 트레이딩뷰 위젯(보기 전용). 숫자는 위젯이 트레이딩뷰에서 직접 받아 그리며, 지표에 따라 지연될 수 있습니다. 이 프로그램은 위젯 안의 숫자를 꺼내 쓰지 않습니다. 추세선은 이 앱 색(빨강 상승 · 파랑 하락)으로 그리지만, 위젯 안 등락 숫자와 S&P500 히트맵의 색은 트레이딩뷰 기본값(초록 상승 · 빨강 하락)이라 반대입니다. 나스닥100 선물, SOX, VIX, 미 국채 금리, 달러 인덱스는 트레이딩뷰가 위젯에 내주지 않아 카드에 적은 대용 심볼로 봅니다. 화면을 연 시각 {formatClock(openedAt)}.
      </p>
    </>
  );
}
