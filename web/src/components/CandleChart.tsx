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
import type { Candle, CandleInterval, CandleJudgment } from "../api/types";
import { chartTime, judgmentMarkers, movingAverage } from "../lib/chart";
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

interface Props {
  candles: Candle[];
  judgments: CandleJudgment[];
  interval: CandleInterval;
  label: string;
}

/** 캔들 + 거래량 + 20봉 이동평균 + 판정 표시(호재 ▲ 아래, 악재 ▼ 위, 판단 보류·중립 ●). */
export function CandleChart({ candles, judgments, interval, label }: Props) {
  const host = useRef<HTMLDivElement>(null);
  const chart = useRef<IChartApi | null>(null);
  const series = useRef<{
    candle: ISeriesApi<"Candlestick">;
    volume: ISeriesApi<"Histogram">;
    ma: ISeriesApi<"Line">;
    markers: ISeriesMarkersPluginApi<Time>;
  } | null>(null);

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
      localization: { locale: "ko-KR", priceFormatter: (p: number) => formatNumber(p, 2) },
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
    const t = (iso: string) => chartTime(iso, interval) as Time;
    s.candle.setData(candles.map((k) => ({ time: t(k.time), open: k.open, high: k.high, low: k.low, close: k.close })));
    s.volume.setData(candles.map((k) => ({ time: t(k.time), value: k.volume, color: k.close >= k.open ? C.upVol : C.downVol })));
    s.ma.setData(movingAverage(candles, MA_PERIOD, interval).map((p) => ({ time: p.time as Time, value: p.value })));
    s.markers.setMarkers(
      judgmentMarkers(candles, judgments, interval, { up: C.up, down: C.down, neutral: C.neutral }).map((m) => ({ ...m, time: m.time as Time })),
    );
    chart.current?.timeScale().fitContent();
  }, [candles, judgments, interval]);

  return <div ref={host} className="chart" role="img" aria-label={label} />;
}
