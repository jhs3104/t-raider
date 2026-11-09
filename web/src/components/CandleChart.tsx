import { useEffect, useRef } from "react";
import {
  CandlestickSeries,
  ColorType,
  CrosshairMode,
  HistogramSeries,
  LineSeries,
  createChart,
  createSeriesMarkers,
  type IChartApi,
  type ISeriesApi,
  type ISeriesMarkersPluginApi,
  type Time,
} from "lightweight-charts";
import type { Candle, CandleInterval, CandleJudgment, MarketCode } from "../api/types";
import { chartCaption, chartTime, crosshairLabel, judgmentMarkers, movingAverage, prependedCount } from "../lib/chart";
import { formatNumber } from "../lib/format";

// 차트 색은 tokens.css와 같은 값이다. 캔버스는 CSS 변수를 읽지 못해서 여기에 다시 적는다.
const C = {
  up: "#f2606b",
  down: "#5b8dff",
  neutral: "#8f9197",
  text: "#8f9197",
  line: "#26282c",
  ma: "#e9e9e6",
  upVol: "rgba(242, 96, 107, 0.22)",
  downVol: "rgba(91, 141, 255, 0.22)",
};

export const MA_PERIOD = 20;

/** 보이는 범위의 왼쪽 끝이 첫 봉에서 이 개수 안으로 들어오면 더 이전 봉을 요청한다. */
const LOAD_OLDER_WITHIN = 10;
/** 처음 맞춤(fitContent)이 일으키는 범위 변화는 사용자가 민 것이 아니므로 잠깐 무시한다. */
const SETTLE_MS = 400;

interface Props {
  candles: Candle[];
  judgments: CandleJudgment[];
  interval: CandleInterval;
  market: MarketCode;
  label: string;
  /** 종목·간격·개수가 바뀌면 달라지는 값. 바뀔 때만 전체 맞춤을 하고, 같으면 보던 범위를 지킨다. */
  resetKey: string;
  /** 왼쪽 끝 근처로 스크롤하면 부른다. 겹침과 끝 판단은 부르는 쪽이 한다. */
  onNeedOlder?: () => void;
  loadingOlder?: boolean;
}

/** 캔들 + 거래량 + 20봉 이동평균 + 판정 표시(호재 ▲ 아래, 악재 ▼ 위, 판단 보류·중립 ●). */
export function CandleChart({ candles, judgments, interval, market, label, resetKey, onNeedOlder, loadingOlder }: Props) {
  const host = useRef<HTMLDivElement>(null);
  const chart = useRef<IChartApi | null>(null);
  const series = useRef<{
    candle: ISeriesApi<"Candlestick">;
    volume: ISeriesApi<"Histogram">;
    ma: ISeriesApi<"Line">;
    markers: ISeriesMarkersPluginApi<Time>;
  } | null>(null);
  const applied = useRef<{ key: string; first: Candle | undefined }>({ key: "", first: undefined });
  const settleUntil = useRef(0);
  const needOlder = useRef(onNeedOlder);
  needOlder.current = onNeedOlder;
  const view = useRef({ interval, market });
  view.current = { interval, market };

  useEffect(() => {
    if (!host.current) return;
    const c = createChart(host.current, {
      autoSize: true,
      layout: {
        background: { type: ColorType.Solid, color: "transparent" },
        textColor: C.text,
        fontFamily: '"Pretendard Variable", Pretendard, system-ui, sans-serif',
        fontSize: 11,
      },
      grid: { vertLines: { color: C.line }, horzLines: { color: C.line } },
      rightPriceScale: { borderColor: C.line },
      timeScale: { borderColor: C.line, timeVisible: true, secondsVisible: false, rightOffset: 3 },
      crosshair: { mode: CrosshairMode.Normal },
      localization: {
        locale: "ko-KR",
        priceFormatter: (p: number) => formatNumber(p, 2),
        timeFormatter: (t: Time) => (typeof t === "number" || typeof t === "string" ? crosshairLabel(t, view.current.interval, view.current.market) : ""),
      },
    });
    c.timeScale().subscribeVisibleLogicalRangeChange((range) => {
      if (!range || Date.now() < settleUntil.current) return;
      if (range.from < LOAD_OLDER_WITHIN) needOlder.current?.();
    });
    const candle = c.addSeries(CandlestickSeries, {
      upColor: C.up,
      downColor: C.down,
      borderUpColor: C.up,
      borderDownColor: C.down,
      wickUpColor: C.up,
      wickDownColor: C.down,
    });
    candle.priceScale().applyOptions({ scaleMargins: { top: 0.08, bottom: 0.26 } });
    const volume = c.addSeries(HistogramSeries, { priceFormat: { type: "volume" }, priceScaleId: "volume", lastValueVisible: false, priceLineVisible: false });
    volume.priceScale().applyOptions({ scaleMargins: { top: 0.84, bottom: 0 } });
    const ma = c.addSeries(LineSeries, { color: C.ma, lineWidth: 1, priceLineVisible: false, lastValueVisible: false, crosshairMarkerVisible: false });
    const markers = createSeriesMarkers(candle, []);
    chart.current = c;
    series.current = { candle, volume, ma, markers };
    return () => {
      series.current = null;
      chart.current = null;
      c.remove();
    };
  }, []);

  useEffect(() => {
    const s = series.current;
    if (!s) return;
    const ts = chart.current?.timeScale();
    const reset = applied.current.key !== resetKey;
    // 최신 봉 갱신이나 이전 봉 이어 붙이기에서는 보던 범위를 지킨다(앞에 붙은 봉 수만큼 밀어서 같은 봉이 같은 자리에 보이게).
    const range = reset ? null : ts?.getVisibleLogicalRange();
    const shift = reset ? 0 : prependedCount(applied.current.first, candles);
    const t = (iso: string) => chartTime(iso, interval, market) as Time;
    s.candle.setData(candles.map((k) => ({ time: t(k.time), open: k.open, high: k.high, low: k.low, close: k.close })));
    s.volume.setData(candles.map((k) => ({ time: t(k.time), value: k.volume, color: k.close >= k.open ? C.upVol : C.downVol })));
    s.ma.setData(movingAverage(candles, MA_PERIOD, interval, market).map((p) => ({ time: p.time as Time, value: p.value })));
    s.markers.setMarkers(
      judgmentMarkers(candles, judgments, interval, { up: C.up, down: C.down, neutral: C.neutral }, market).map((m) => ({ ...m, time: m.time as Time })),
    );
    if (reset) {
      settleUntil.current = Date.now() + SETTLE_MS;
      ts?.fitContent();
    } else if (range && shift > 0) {
      ts?.setVisibleLogicalRange({ from: range.from + shift, to: range.to + shift });
    }
    applied.current = { key: resetKey, first: candles[0] };
  }, [candles, judgments, interval, market, resetKey]);

  return (
    <>
      <div ref={host} className="chart" role="img" aria-label={label} />
      <p className="source-note" style={{ marginTop: 6 }}>
        {chartCaption(market, interval)}
        {loadingOlder ? " · 이전 봉 불러오는 중" : ""}
      </p>
    </>
  );
}
