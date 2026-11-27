import { useEffect, useMemo, useRef, useState } from "react";
import {
  CandlestickSeries,
  ColorType,
  CrosshairMode,
  HistogramSeries,
  LineSeries,
  LineStyle,
  type IPriceLine,
  createChart,
  createSeriesMarkers,
  type IChartApi,
  type ISeriesApi,
  type ISeriesMarkersPluginApi,
  type Time,
} from "lightweight-charts";
import type { Candle, CandleInterval, CandleJudgment, ChartLevels, Drawing, DrawingInput, MarketCode } from "../api/types";
import { barJudgmentSummaries, chartCaption, chartTime, chartTimeToMs, crosshairLabel, judgmentCountParts, judgmentMarkers, movingAverage, parseInstant, prependedCount } from "../lib/chart";
import { formatNumber } from "../lib/format";
import { IMPACT_LABEL } from "../lib/labels";
import { applyClick, levelTitle, trendSegment, type DrawingTool, type Pt } from "../lib/levels";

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
  /** 차트에 표시할 판정. 한 모델의 판정만 넘긴다(봉마다 방향별 표시 하나, 건수는 기사 수). */
  judgments: CandleJudgment[];
  /** judgments를 낸 판정 모델. 봉에 마우스를 올리면 보이는 요약에 적는다. */
  judgmentModelId?: string | null;
  interval: CandleInterval;
  market: MarketCode;
  label: string;
  /** 종목·간격·개수가 바뀌면 달라지는 값. 바뀔 때만 전체 맞춤을 하고, 같으면 보던 범위를 지킨다. */
  resetKey: string;
  /** 왼쪽 끝 근처로 스크롤하면 부른다. 겹침과 끝 판단은 부르는 쪽이 한다. */
  onNeedOlder?: () => void;
  loadingOlder?: boolean;
  /** 서버가 계산한 지지·저항선과 추세선. showAuto가 꺼져 있으면 그리지 않는다. */
  levels?: ChartLevels | null;
  showAuto?: boolean;
  /** 사용자가 직접 그은 선(연두색). */
  drawings?: Drawing[];
  /** 지금 고른 그리기 도구. 있으면 차트를 누를 때 선을 만든다. */
  tool?: DrawingTool | null;
  onDraw?: (input: DrawingInput) => void;
}

/** 자동 선은 상승·하락 색을 흐리게, 직접 그은 선은 포인트 연두로 그려 서로 구분한다. */
const LINE = { resistance: "rgba(242, 96, 107, 0.75)", support: "rgba(91, 141, 255, 0.75)", auto: "#b9bbc1", manual: "#c9f26b" };

/** 캔들 + 거래량 + 20봉 이동평균 + 판정 표시(봉마다 호재 ▲ 아래, 악재 ▼ 위 하나씩). 봉에 마우스를 올리면 그 봉의 판정 요약이 보인다. */
export function CandleChart({ candles, judgments, judgmentModelId, interval, market, label, resetKey, onNeedOlder, loadingOlder, levels, showAuto = true, drawings = [], tool = null, onDraw }: Props) {
  const overlays = useRef<{ lines: IPriceLine[]; series: ISeriesApi<"Line">[] }>({ lines: [], series: [] });
  const draw = useRef({ tool, onDraw, candles, pending: null as Pt | null });
  draw.current = { ...draw.current, tool, onDraw, candles };
  const [pendingPt, setPendingPt] = useState<Pt | null>(null);
  const [hoverTime, setHoverTime] = useState<string | number | null>(null);
  // 요약 상자는 마우스가 있는 반대쪽에 둔다. 올려 둔 봉을 상자가 가리지 않게 한다.
  const [hoverLeftHalf, setHoverLeftHalf] = useState(false);
  const summaries = useMemo(() => barJudgmentSummaries(candles, judgments, interval, market), [candles, judgments, interval, market]);
  const hovered = hoverTime == null ? undefined : summaries.get(hoverTime);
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
    c.subscribeClick((param) => {
      const d = draw.current;
      if (!d.tool || !param.point) return;
      const time = param.time ?? c.timeScale().coordinateToTime(param.point.x);
      const price = candle.coordinateToPrice(param.point.y);
      if (time == null || price == null || typeof time === "object") return;
      const click = { t: chartTimeToMs(time, d.candles, view.current.interval, view.current.market), p: price };
      const step = applyClick(d.tool, d.pending, click);
      d.pending = step.pending;
      setPendingPt(step.pending);
      if (step.created) d.onDraw?.(step.created);
    });
    c.subscribeCrosshairMove((param) => {
      const time = param.point ? param.time : undefined;
      setHoverTime(typeof time === "string" || typeof time === "number" ? time : null);
      if (param.point) setHoverLeftHalf(param.point.x < (host.current?.clientWidth ?? 0) / 2);
    });
    chart.current = c;
    series.current = { candle, volume, ma, markers };
    return () => {
      series.current = null;
      chart.current = null;
      overlays.current = { lines: [], series: [] };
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
      judgmentMarkers(candles, judgments, interval, { up: C.up, down: C.down }, market).map((m) => ({ ...m, time: m.time as Time })),
    );
    if (reset) {
      settleUntil.current = Date.now() + SETTLE_MS;
      ts?.fitContent();
    } else if (range && shift > 0) {
      ts?.setVisibleLogicalRange({ from: range.from + shift, to: range.to + shift });
    }
    applied.current = { key: resetKey, first: candles[0] };
  }, [candles, judgments, interval, market, resetKey]);

  // 도구를 바꾸거나 끄면(Escape 포함) 첫 점을 버린다.
  useEffect(() => {
    draw.current.pending = null;
    setPendingPt(null);
  }, [tool, interval]);

  // 자동 선(지지·저항 가격선, 추세선)과 직접 그은 선을 다시 그린다.
  useEffect(() => {
    const c = chart.current;
    const s = series.current;
    if (!c || !s) return;
    const o = overlays.current;
    o.lines.forEach((l) => s.candle.removePriceLine(l));
    o.series.forEach((x) => c.removeSeries(x));
    o.lines = [];
    o.series = [];
    const lastMs = candles.length ? parseInstant(candles[candles.length - 1]!.time).getTime() : 0;
    const t = (ms: number) => chartTime(new Date(ms).toISOString(), interval, market) as Time;
    const addLine = (points: Pt[], color: string, lineStyle: LineStyle, lineWidth: 1 | 2) => {
      if (points.length < 2) return;
      // 오른쪽으로 늘린 선이 가격 눈금을 끌고 가지 않게 자동 눈금 범위에서 뺀다(선이 범위를 벗어나면 화면 밖으로 잘린다).
      const ls = c.addSeries(LineSeries, {
        color,
        lineWidth,
        lineStyle,
        priceLineVisible: false,
        lastValueVisible: false,
        crosshairMarkerVisible: false,
        autoscaleInfoProvider: () => null,
      });
      ls.setData(points.map((p) => ({ time: t(p.t), value: p.p })));
      o.series.push(ls);
    };
    if (showAuto && levels) {
      for (const lv of levels.levels) {
        o.lines.push(
          s.candle.createPriceLine({
            price: lv.price,
            color: lv.kind === "RESISTANCE" ? LINE.resistance : LINE.support,
            lineWidth: 1,
            lineStyle: LineStyle.Dashed,
            axisLabelVisible: false,
            title: levelTitle(lv, market),
          }),
        );
      }
      for (const tl of levels.trendLines) {
        const pts = [tl.from, tl.to, tl.last].map((p) => ({ t: parseInstant(p.time).getTime(), p: p.price }));
        addLine(pts.filter((p, i) => i === 0 || p.t > pts[i - 1]!.t), LINE.auto, tl.broken ? LineStyle.SparseDotted : LineStyle.Dotted, 1);
      }
    }
    for (const d of drawings) {
      if (d.kind === "HORIZONTAL" && d.price != null) {
        o.lines.push(s.candle.createPriceLine({ price: d.price, color: LINE.manual, lineWidth: 1, lineStyle: LineStyle.Solid, axisLabelVisible: true, title: "내 선" }));
      } else if (d.kind === "TREND" && d.from && d.to) {
        const a = { t: parseInstant(d.from.time).getTime(), p: d.from.price };
        const b = { t: parseInstant(d.to.time).getTime(), p: d.to.price };
        addLine(trendSegment(a, b, lastMs), LINE.manual, LineStyle.Solid, 2);
      }
    }
    // 추세선을 그리는 중이면 첫 점을 표시한다.
    if (pendingPt) {
      const mark = c.addSeries(LineSeries, { color: LINE.manual, lineWidth: 1, pointMarkersVisible: true, priceLineVisible: false, lastValueVisible: false, crosshairMarkerVisible: false });
      mark.setData([{ time: t(pendingPt.t), value: pendingPt.p }]);
      o.series.push(mark);
    }
  }, [levels, showAuto, drawings, candles, interval, market, pendingPt]);

  return (
    <>
      <div className="chart-wrap">
        <div ref={host} className="chart" role="img" aria-label={label} style={tool ? { cursor: "crosshair" } : undefined} />
        {hovered && hoverTime != null ? (
          // 마우스로만 보이는 요약이다. 같은 내용은 아래 판정 기록 표에 있으므로 보조 기술에는 숨긴다.
          <div className={hoverLeftHalf ? "chart-hover chart-hover--right" : "chart-hover"} aria-hidden="true">
            <p className="chart-hover__head">
              <span className="num">{crosshairLabel(hoverTime, interval, market)}</span>
              {judgmentModelId ? (
                <>
                  {" · AI 판정 "}
                  <span className="id">{judgmentModelId}</span>
                </>
              ) : (
                " · AI 판정"
              )}
            </p>
            <p className="chart-hover__counts num">
              {judgmentCountParts(hovered).map((p, i) => (
                <span key={p.label}>
                  {i > 0 ? " · " : ""}
                  <span className={p.tone}>
                    {p.label} {p.count}
                  </span>
                </span>
              ))}
            </p>
            {hovered.headlines.length > 0 ? (
              <ul className="chart-hover__list">
                {hovered.headlines.map((h, i) => (
                  <li key={i}>
                    <span className={`chart-hover__verdict num ${h.verdict === "POSITIVE" ? "up" : "down"}`}>
                      {h.verdict === "POSITIVE" ? "▲" : "▼"} {IMPACT_LABEL[h.verdict]} {Math.round(h.probability * 100)}%
                    </span>
                    <span className="chart-hover__title">{h.title}</span>
                  </li>
                ))}
              </ul>
            ) : null}
            {hovered.more > 0 ? <p className="chart-hover__more">호재·악재 외 {hovered.more}건 · 전체는 아래 판정 기록</p> : null}
          </div>
        ) : null}
      </div>
      <p className="source-note" style={{ marginTop: 6 }}>
        {chartCaption(market, interval)}
        {loadingOlder ? " · 이전 봉 불러오는 중" : ""}
      </p>
    </>
  );
}
