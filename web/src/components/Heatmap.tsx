import { useEffect, useMemo, useRef, useState } from "react";
import type { Heatmap as HeatmapData, HeatmapItem } from "../api/types";
import { formatChangeRate } from "../lib/format";
import { NO_DATA_COLOR, heatColor, heatTextColor } from "../lib/heatColor";
import { layoutSectors, type Placed, type PlacedSector } from "../lib/treemap";

const GAP = 1;
const HEADER = 18;
/** 이 넓이(px²) 이상인 칸만 Tab으로 오간다. 더 작은 칸은 마우스로만 닿고 같은 정보는 업종 머리띠와 툴팁에서 본다. */
const FOCUSABLE_AREA = 1600;

interface Props {
  data: HeatmapData;
  market: "KR" | "US";
}

interface Active {
  cell: Placed<HeatmapItem>;
  sector: string;
}

function chartHeight(width: number): number {
  if (width < 520) return Math.round(Math.max(width * 1.3, 420));
  return Math.round(Math.min(Math.max(width * 0.52, 380), 640));
}

/** 업종 안 종목의 비중 가중 평균 등락률. 시세 있는 종목만 센다. 하나도 없으면 null. */
function sectorAverage(items: HeatmapItem[]): number | null {
  let w = 0;
  let sum = 0;
  for (const it of items) {
    if (it.changeRate == null) continue;
    w += it.weight;
    sum += it.weight * it.changeRate;
  }
  return w > 0 ? sum / w : null;
}

function describe(it: HeatmapItem, sector: string): string {
  const change = it.changeRate == null ? "시세 없음" : formatChangeRate(it.changeRate);
  return `${it.name} ${it.symbol}, ${sector}, 등락 ${change}, 지수 비중 ${it.weight.toFixed(2)}%`;
}

export function Heatmap({ data, market }: Props) {
  const wrap = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(0);
  const [active, setActive] = useState<Active | null>(null);

  useEffect(() => {
    const el = wrap.current;
    if (!el) return;
    setWidth(Math.floor(el.getBoundingClientRect().width));
    const ro = new ResizeObserver((entries) => setWidth(Math.floor(entries[0]!.contentRect.width)));
    ro.observe(el);
    return () => ro.disconnect();
  }, []);

  const height = chartHeight(width);
  const sectors = useMemo(
    () => (width > 0 ? layoutSectors(data.sectors, (i: HeatmapItem) => i.weight, width, height, HEADER) : []),
    [data.sectors, width, height],
  );

  return (
    <div
      ref={wrap}
      className="heatmap"
      style={{ height }}
      role="group"
      aria-label={`${data.label} 히트맵. 칸 넓이는 지수 비중, 색은 전일 대비 등락률`}
      onMouseLeave={() => setActive(null)}
    >
      {sectors.map((s) => (
        <Sector key={s.name} sector={s} market={market} onActive={setActive} />
      ))}
      {active ? <Tooltip active={active} width={width} height={height} /> : null}
    </div>
  );
}

function Sector({ sector: s, market, onActive }: { sector: PlacedSector<HeatmapItem>; market: "KR" | "US"; onActive: (a: Active | null) => void }) {
  const avg = sectorAverage(s.cells.map((c) => c.item));
  const showAvg = s.w > 120;
  return (
    <div className="hm-sector" style={{ left: s.x, top: s.y, width: s.w, height: s.h }}>
      {s.header > 0 ? (
        <div className="hm-sector__head" style={{ height: s.header - GAP }} title={s.name}>
          <span className="hm-sector__name">{s.name}</span>
          {showAvg && avg != null ? <span className={`hm-sector__avg num ${avg > 0 ? "up" : avg < 0 ? "down" : ""}`}>{formatChangeRate(avg, 1)}</span> : null}
        </div>
      ) : null}
      {s.cells.map((c) => (
        <Cell key={c.item.symbol} cell={c} sector={s} market={market} onActive={onActive} />
      ))}
    </div>
  );
}

function Cell({ cell, sector, market, onActive }: { cell: Placed<HeatmapItem>; sector: PlacedSector<HeatmapItem>; market: "KR" | "US"; onActive: (a: Active | null) => void }) {
  const it = cell.item;
  const w = cell.w - GAP;
  const h = cell.h - GAP;
  const rate = it.changeRate;
  const label = cellLabel(it, w, h, market);
  const fs = Math.max(10, Math.min(24, Math.sqrt(w * h) / 5.5));
  return (
    <a
      className="hm-cell"
      href={`#/instrument/${encodeURIComponent(it.symbol)}`}
      aria-label={describe(it, sector.name)}
      tabIndex={w * h >= FOCUSABLE_AREA ? 0 : -1}
      data-nodata={rate == null ? "" : undefined}
      style={{
        left: cell.x - sector.x,
        top: cell.y - sector.y,
        width: w,
        height: h,
        background: rate == null ? NO_DATA_COLOR : heatColor(rate),
        color: heatTextColor(rate),
      }}
      onMouseEnter={() => onActive({ cell, sector: sector.name })}
      onFocus={() => onActive({ cell, sector: sector.name })}
      onBlur={() => onActive(null)}
    >
      {label ? (
        <span className="hm-cell__text" style={{ fontSize: fs }}>
          <span className="hm-cell__name">{label.text}</span>
          {label.showRate ? <span className="hm-cell__rate num">{rate == null ? "—" : formatChangeRate(rate, 1)}</span> : null}
        </span>
      ) : null}
    </a>
  );
}

/** 칸에 글자를 넣을 수 있는지와 무엇을 넣을지. 이름이 안 들어가면 미국은 티커로 줄이고, 그래도 안 들어가면 비운다. */
export function cellLabel(it: HeatmapItem, w: number, h: number, market: "KR" | "US"): { text: string; showRate: boolean } | null {
  if (w < 30 || h < 18) return null;
  const fs = Math.max(10, Math.min(24, Math.sqrt(w * h) / 5.5));
  const charW = fs * 0.62;
  const fits = (s: string) => s.length * charW <= w - 8;
  // 국내는 종목 코드가 숫자라 알아볼 수 없다. 이름이 길면 말줄임으로 줄이고 코드로 바꾸지 않는다.
  const text = fits(it.name) ? it.name : market === "KR" ? (w >= 44 ? it.name : null) : fits(it.symbol) ? it.symbol : null;
  if (!text) return null;
  return { text, showRate: h >= fs * 2.4 + 4 && w >= fs * 3.4 };
}

function Tooltip({ active, width, height }: { active: Active; width: number; height: number }) {
  const { cell, sector } = active;
  const it = cell.item;
  const TW = 200;
  const TH = 96;
  const ax = cell.x + (cell.w - GAP) / 2;
  const left = Math.min(Math.max(ax - TW / 2, 0), Math.max(width - TW, 0));
  const below = cell.y + cell.h + 8 + TH <= height;
  const top = below ? cell.y + cell.h + 8 : Math.max(cell.y - TH - 8, 0);
  const rate = it.changeRate;
  return (
    <div className="hm-tip" style={{ left, top, width: TW }} aria-hidden="true">
      <div className="hm-tip__name">{it.name}</div>
      <div className="hm-tip__sub">
        <span className="hm-tip__code">{it.symbol}</span> · {sector}
      </div>
      <div className="hm-tip__row">
        <span>등락</span>
        <span className={`num ${rate == null ? "" : rate > 0 ? "up" : rate < 0 ? "down" : ""}`}>{rate == null ? "시세 없음" : formatChangeRate(rate)}</span>
      </div>
      <div className="hm-tip__row">
        <span>지수 비중</span>
        <span className="num">{it.weight.toFixed(2)}%</span>
      </div>
    </div>
  );
}

/** 색 범례: 파랑 -3% … 회색 0 … 빨강 +3%, 시세 없음. */
export function HeatmapLegend() {
  const stops = [-0.03, -0.02, -0.01, 0, 0.01, 0.02, 0.03];
  return (
    <div className="hm-legend" aria-hidden="true">
      <span className="hm-legend__end num">−3%</span>
      <span className="hm-legend__bar" style={{ background: `linear-gradient(to right, ${stops.map((s) => heatColor(s)).join(", ")})` }} />
      <span className="hm-legend__end num">+3%</span>
      <span className="hm-legend__none">
        <span className="hm-legend__swatch" style={{ background: NO_DATA_COLOR }} />
        시세 없음
      </span>
    </div>
  );
}
